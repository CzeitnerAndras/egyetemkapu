package com.egyetemkapu.service;

import com.egyetemkapu.model.Flyer;
import com.egyetemkapu.model.FlyerPage;
import com.egyetemkapu.model.FlyerProduct;
import com.egyetemkapu.repository.FlyerRepository;
import com.egyetemkapu.service.FlyerCatalogParser.DiscoveredPaper;
import com.egyetemkapu.service.FlyerCatalogParser.ParsedCatalog;
import com.egyetemkapu.service.FlyerCatalogParser.ParsedPage;
import com.egyetemkapu.service.FlyerCatalogParser.ParsedProduct;
import com.egyetemkapu.service.FlyerCatalogParser.TextRun;
import com.egyetemkapu.service.flyer.CoopFlyerExtractor;
import com.egyetemkapu.service.flyer.CoopPageOcr;
import com.egyetemkapu.service.flyer.FlyerExtractorRegistry;
import com.egyetemkapu.service.flyer.FlyerProductExtractor;
import com.egyetemkapu.service.flyer.RossmannPrintedNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

@Service
public class FlyerSyncService {

    private static final Logger log = LoggerFactory.getLogger(FlyerSyncService.class);
    private static final List<String> STORES = List.of(
            "aldi", "spar", "penny", "tesco", "auchan", "coop", "lidl", "rossmann", "dm", "metro", "real", "cba",
            "mediamarkt");
    private static final int LIDL_MAX_PDF_PAGES = 80;
    private static final int LIDL_SCAN_LIMIT = 16;
    private static final int LIDL_MAX_CATALOGS = 8;
    private static final String LIDL_OVERVIEW = "https://www.lidl.hu/c/szorolap/s10013623";
    private static final String ROSSMANN_LIST = "https://magazin.microservices.rossmann.hu/api/magazines";
    private static final String DM_PAGE =
            "https://content.services.dmtech.com/rootpage-dm-shop-hu-hu/magazin-1616174";
    private static final String METRO_FEED =
            "https://components.me-catalogues.metronom.com/api/catalog-filter"
                    + "?resolution=600&feeds=metro-nagykereskedelem&collection_id=6365"
                    + "&metatags%5B%5D=channel=website";
    private static final List<String> METRO_IMAGE_SIZES = List.of("at1200", "at1000", "at1600", "at800", "at600");
    private static final int METRO_MAX_CATALOGS = 8;
    private static final String REAL_PAGE = "https://real.hu/aktualis-ajanlataink/";
    private static final int REAL_MAX_CATALOGS = 6;
    private static final int REAL_MAX_PDF_PAGES = 16;
    private static final String CBA_OFFERS = "https://www.cba.hu/aktualis-ajanlataink/";
    private static final String CBA_HOME = "https://www.cba.hu/";
    private static final int CBA_MAX_CATALOGS = 8;
    private static final String MEDIA_MARKT_OFFERS = "https://www.mediamarkt.hu/hu/campaign/promocioink";
    private static final int MEDIA_MARKT_MAX_CATALOGS = 6;
    private static final List<String> DM_IMAGE_SIZES = List.of("at1200", "at1000", "at1600", "at800", "at600");
    private static final String TESCO_GRAPHQL = "https://api.prod.retail.tesco.com/marketing/leaflets-be/graphql";
    private static final int PRODUCT_PARSER_GENERATION = 5;

    private final FlyerRepository flyerRepository;
    private final FlyerPersistenceService flyerPersistenceService;
    private final FlyerHttpClient httpClient;
    private final FlyerCatalogParser parser;
    private final FlyerPdfExtractor pdfExtractor;
    private final FlyerExtractorRegistry extractors;
    private final CoopPageOcr coopPageOcr;
    private final Clock clock;
    private final FlyerSyncLog syncLog;
    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private final AtomicBoolean rossmannRefreshed = new AtomicBoolean(false);
    private final AtomicBoolean dmRefreshed = new AtomicBoolean(false);
    private final AtomicBoolean metroRefreshed = new AtomicBoolean(false);
    private final AtomicBoolean realRefreshed = new AtomicBoolean(false);
    private final AtomicBoolean cbaRefreshed = new AtomicBoolean(false);
    private final AtomicBoolean mediaMarktRefreshed = new AtomicBoolean(false);
    private final ConcurrentHashMap<Long, Integer> layoutApplied = new ConcurrentHashMap<>();
    private final Set<Long> layoutQueued = ConcurrentHashMap.newKeySet();
    private static final int COOP_READ_GENERATION = 5;
    private final ConcurrentHashMap<Long, Integer> coopReadApplied = new ConcurrentHashMap<>();
    private final Set<Long> coopRereadQueued = ConcurrentHashMap.newKeySet();
    private volatile LocalDateTime lastLayoutRetryAt;

    public FlyerSyncService(
            FlyerRepository flyerRepository,
            FlyerPersistenceService flyerPersistenceService,
            FlyerHttpClient httpClient,
            FlyerCatalogParser parser,
            FlyerPdfExtractor pdfExtractor,
            FlyerExtractorRegistry extractors,
            CoopPageOcr coopPageOcr,
            Clock clock,
            FlyerSyncLog syncLog) {
        this.flyerRepository = flyerRepository;
        this.flyerPersistenceService = flyerPersistenceService;
        this.httpClient = httpClient;
        this.parser = parser;
        this.pdfExtractor = pdfExtractor;
        this.extractors = extractors;
        this.coopPageOcr = coopPageOcr;
        this.clock = clock;
        this.syncLog = syncLog;
    }

    // --- Store order ---
    public static List<String> stores() {
        return STORES;
    }

    // --- Sync ---
    @Scheduled(cron = "0 30 6 * * *", zone = "Europe/Budapest")
    public void scheduledSync() {
        syncAll();
    }

    @Async
    public void refreshAsync() {
        syncAll();
    }

    public boolean reserveStoreRetry(String store) {
        if (store == null || !STORES.contains(store)) {
            throw new IllegalArgumentException("unknown store");
        }
        return syncing.compareAndSet(false, true);
    }

    @Async
    public void runReservedStoreRetry(String store) {
        try {
            LocalDate today = LocalDate.now(clock);
            switch (store) {
                case "coop" -> syncCoop(today);
                case "aldi" -> syncAldi(today);
                case "spar" -> syncSpar(today);
                case "penny" -> syncPenny(today);
                case "tesco" -> syncTesco(today);
                case "auchan" -> syncAuchan(today);
                case "lidl" -> syncLidl(today);
                case "rossmann" -> syncRossmann(today);
                case "dm" -> syncDm(today);
                case "metro" -> syncMetro(today);
                case "real" -> syncReal(today);
                case "cba" -> syncCba(today);
                case "mediamarkt" -> syncMediaMarkt(today);
                default -> log.warn("No flyer retry for store {}", store);
            }
        } finally {
            syncing.set(false);
        }
    }

    public void syncAll() {
        if (!syncing.compareAndSet(false, true)) {
            return;
        }
        try {
            LocalDate today = LocalDate.now(clock);
            syncSpar(today);
            syncAldi(today);
            syncPenny(today);
            syncTesco(today);
            syncAuchan(today);
            syncLidl(today);
            syncRossmann(today);
            syncDm(today);
            syncMetro(today);
            syncReal(today);
            syncCba(today);
            syncMediaMarkt(today);
            syncCoop(today);
        } finally {
            lastLayoutRetryAt = LocalDateTime.now(clock);
            syncing.set(false);
        }
    }

    // --- Sync log ---
    private void tracked(String store, Supplier<Integer> body) {
        LocalDateTime started = LocalDateTime.now(clock);
        int count = 0;
        String error = null;
        try {
            count = body.get();
        } catch (Exception e) {
            error = e.getMessage() == null || e.getMessage().isBlank()
                    ? e.getClass().getSimpleName()
                    : e.getMessage();
            log.warn("{} flyer sync failed: {}", store, error);
        }
        try {
            syncLog.record(store, started, LocalDateTime.now(clock), error == null ? count : 0, error);
        } catch (Exception e) {
            log.warn("{} flyer sync log failed: {}", store, e.getMessage());
        }
    }

    private static int productCount(List<ParsedCatalog> catalogs) {
        int count = 0;
        if (catalogs == null) {
            return 0;
        }
        for (ParsedCatalog catalog : catalogs) {
            if (catalog != null && catalog.products() != null) {
                count += catalog.products().size();
            }
        }
        return count;
    }

    // --- Stores ---
    public void syncAldi(LocalDate today) {
        tracked("aldi", () -> {
            String html = httpClient.getText("https://www.aldi.hu/online-akcios-ujsag");
            List<DiscoveredPaper> papers = parser.discoverAldiPublications(html, today);
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (DiscoveredPaper paper : papers) {
                String dataJson = safeText(trimUrl(paper.officialUrl()) + "data.json");
                String spreadsJson = safeText(trimUrl(paper.officialUrl()) + "spreads.json");
                ParsedCatalog catalog = parser.parsePublitas(paper, dataJson, spreadsJson);
                if (catalog.pages().isEmpty() && catalog.paper().pdfUrl() != null) {
                    catalog = withPdfPages(catalog, extractors.forStore("aldi"));
                }
                if (catalog.products().isEmpty()) {
                    catalog = withAldiLayoutProducts(catalog);
                }
                catalog = extractors.forStore("aldi").fillProducts(catalog);
                if (keepCatalog(catalog, today)) {
                    catalogs.add(catalog);
                }
            }
            flyerPersistenceService.replaceStore("aldi", catalogs, LocalDateTime.now(clock));
            return productCount(catalogs);
        });
    }

    public void syncSpar(LocalDate today) {
        tracked("spar", () -> {
            String html = safeText("https://www.spar.hu/ajanlatok");
            List<DiscoveredPaper> papers = parser.discoverSparPdfs(html, today);
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (DiscoveredPaper paper : papers) {
                if (catalogs.size() >= 6) {
                    break;
                }
                if (!FlyerCatalogParser.isCurrentOrUpcoming(paper.validFrom(), paper.validTo(), today)) {
                    continue;
                }
                try {
                    ParsedCatalog catalog = extractSparCatalog(paper);
                    if (catalog != null) {
                        catalogs.add(catalog);
                    }
                } catch (Exception e) {
                    log.warn("SPAR flyer failed for {} ({})", paper.title(), e.getMessage());
                } catch (OutOfMemoryError e) {
                    log.warn("SPAR flyer ran out of memory for {}", paper.title());
                }
            }
            flyerPersistenceService.replaceStore("spar", catalogs, LocalDateTime.now(clock));
            return productCount(catalogs);
        });
    }

    public void syncPenny(LocalDate today) {
        tracked("penny", () -> {
            String html = safeText("https://www.penny.hu/ajanlatok");
            String reklam = safeText("https://www.penny.hu/reklamujsag");
            List<DiscoveredPaper> papers = parser.discoverPennyPapers(html + "\n" + reklam, today);
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (DiscoveredPaper paper : papers) {
                ParsedCatalog catalog;
                if (FlyerCatalogParser.isPennyReweUrl(paper.officialUrl())) {
                    String leafletHtml = safeText(trimUrl(paper.officialUrl()));
                    if (!FlyerCatalogParser.looksLikePennyLeaflet(leafletHtml)) {
                        continue;
                    }
                    catalog = withPennyPageTexts(parser.parsePennyLeaflet(paper, leafletHtml), leafletHtml);
                } else if (paper.officialUrl().contains("publitas") || paper.officialUrl().contains("szorolap")) {
                    String dataJson = safeText(trimUrl(paper.officialUrl()) + "data.json");
                    String spreadsJson = safeText(trimUrl(paper.officialUrl()) + "spreads.json");
                    catalog = extractors.forStore("penny").fillProducts(
                            parser.parsePublitas(paper, dataJson, spreadsJson));
                } else if (paper.pdfUrl() != null) {
                    FlyerProductExtractor extractor = extractors.forStore("penny");
                    List<ParsedPage> pages = pdfExtractor.extractPages(safeBytes(paper.pdfUrl()), extractor);
                    catalog = extractor.fillProducts(new ParsedCatalog(paper, pages, List.of()));
                } else {
                    continue;
                }
                if (keepCatalog(catalog, today) && (!catalog.pages().isEmpty() || !catalog.products().isEmpty())) {
                    catalogs.add(catalog);
                }
            }
            if (catalogs.isEmpty()) {
                List<ParsedProduct> products = parser.extractHtmlProducts(html + "\n" + reklam);
                if (!products.isEmpty()) {
                    DiscoveredPaper offers = new DiscoveredPaper(
                            "penny",
                            "PENNY aktuális ajánlatok",
                            "https://www.penny.hu/ajanlatok",
                            null,
                            "penny:ajanlatok",
                            today.minusDays(3),
                            today.plusDays(4)
                    );
                    catalogs.add(new ParsedCatalog(
                            offers,
                            List.of(new ParsedPage(1, null, joinNames(products))),
                            products
                    ));
                }
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("penny", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    public void syncTesco(LocalDate today) {
        if (recentlySynced("tesco") && !tescoProductsLookWrong()) {
            return;
        }
        tracked("tesco", () -> {
            String json = safePostJson(TESCO_GRAPHQL, parser.tescoGraphqlBody(today));
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (ParsedCatalog catalog : parser.parseTescoGraphql(json, today)) {
                ParsedCatalog withProducts = tescoWithProducts(catalog);
                if (withProducts.pages().isEmpty() && withProducts.products().isEmpty()) {
                    continue;
                }
                catalogs.add(withProducts);
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("tesco", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    public void syncAuchan(LocalDate today) {
        tracked("auchan", () -> {
            String html = safeText("https://auchan.hu/") + "\n" + safeText("https://auchan.hu/katalogusok");
            List<DiscoveredPaper> papers = parser.discoverAuchanPapers(html, today);
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (DiscoveredPaper paper : papers) {
                if (!keepCatalogPaper(paper, today) || catalogs.size() >= 8) {
                    continue;
                }
                String catalogHtml = safeText(paper.officialUrl());
                if (catalogHtml.isBlank()) {
                    continue;
                }
                ParsedCatalog catalog = extractors.forStore("auchan")
                        .fillProducts(parser.parseAuchanIpaper(paper, catalogHtml));
                if (keepCatalog(catalog, today)) {
                    catalogs.add(catalog);
                }
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("auchan", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    public void syncLidl(LocalDate today) {
        tracked("lidl", () -> {
            String html = safeText(LIDL_OVERVIEW);
            List<DiscoveredPaper> papers = parser.discoverLidlPapers(html);
            List<ParsedCatalog> catalogs = new ArrayList<>();
            FlyerProductExtractor extractor = extractors.forStore("lidl");
            for (DiscoveredPaper paper : papers) {
                if (catalogs.size() >= LIDL_SCAN_LIMIT) {
                    break;
                }
                String api = FlyerCatalogParser.lidlFlyerUrl(paper.sourceKey());
                if (api == null) {
                    continue;
                }
                ParsedCatalog catalog = parser.parseLidlFlyer(paper, safeText(api));
                if (!keepCatalog(catalog, today)) {
                    continue;
                }
                catalogs.add(catalog);
            }
            catalogs.sort(Comparator
                    .comparing((ParsedCatalog catalog) -> lidlStartsLater(catalog, today))
                    .thenComparing(catalog -> catalog.paper().validFrom(), Comparator.nullsLast(Comparator.naturalOrder())));
            if (catalogs.size() > LIDL_MAX_CATALOGS) {
                catalogs = new ArrayList<>(catalogs.subList(0, LIDL_MAX_CATALOGS));
            }
            List<ParsedCatalog> stored = new ArrayList<>();
            for (ParsedCatalog catalog : catalogs) {
                stored.add(withLidlPdfProducts(catalog, extractor));
            }
            if (!stored.isEmpty()) {
                flyerPersistenceService.replaceStore("lidl", stored, LocalDateTime.now(clock));
            }
            return productCount(stored);
        });
    }

    @Async
    public void refreshRossmannOnce() {
        if (!rossmannRefreshed.compareAndSet(false, true)) {
            return;
        }
        syncRossmann(LocalDate.now(clock));
    }

    public void syncRossmann(LocalDate today) {
        tracked("rossmann", () -> {
            String list = safeText(ROSSMANN_LIST);
            if (list.isBlank()) {
                return 0;
            }
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (DiscoveredPaper paper : parser.discoverRossmannPapers(list)) {
                if (catalogs.size() >= 8) {
                    break;
                }
                String detail = FlyerCatalogParser.rossmannMagazineJsonUrl(paper.officialUrl());
                if (detail == null) {
                    continue;
                }
                String magazine = safeText(detail);
                ParsedCatalog catalog = extractors.forStore("rossmann").fillProducts(
                        withRossmannPrintedNames(parser.parseRossmannMagazine(paper, magazine), magazine));
                if (!keepCatalog(catalog, today)) {
                    continue;
                }
                catalogs.add(catalog);
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("rossmann", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    private ParsedCatalog withRossmannPrintedNames(ParsedCatalog catalog, String magazineJson) {
        if (catalog == null || catalog.pages() == null || catalog.pages().isEmpty()) {
            return catalog;
        }
        byte[] pdf = rossmannPdf(magazineJson);
        if (pdf.length == 0) {
            return catalog;
        }
        Map<Integer, List<TextRun>> layout = pdfExtractor.extractLayout(pdf);
        if (layout == null || layout.isEmpty()) {
            return catalog;
        }
        List<ParsedPage> pages = new ArrayList<>();
        List<ParsedProduct> products = new ArrayList<>();
        boolean printed = false;
        for (ParsedPage page : catalog.pages()) {
            List<ParsedProduct> names = RossmannPrintedNames.read(
                    layout.get(page.pageNumber()), page.pageNumber());
            if (names.isEmpty()) {
                pages.add(page);
                if (catalog.products() != null) {
                    for (ParsedProduct product : catalog.products()) {
                        if (product.pageNumber() == page.pageNumber()) {
                            products.add(product);
                        }
                    }
                }
                continue;
            }
            printed = true;
            products.addAll(names);
            pages.add(new ParsedPage(page.pageNumber(), page.imageUrl(), joinProductNames(names)));
        }
        if (!printed) {
            return catalog;
        }
        return new ParsedCatalog(catalog.paper(), pages, products);
    }

    private byte[] rossmannPdf(String magazineJson) {
        String url = FlyerCatalogParser.rossmannMagazinePdfUrl(magazineJson);
        if (url == null) {
            return new byte[0];
        }
        try {
            FlyerUrlPolicy.assertResolvesToPublicAddress(url);
            byte[] bytes = httpClient.getBytes(url, "https://shop.rossmann.hu/magazin");
            return bytes == null ? new byte[0] : bytes;
        } catch (RuntimeException ex) {
            log.warn("Rossmann flyer pdf was not readable: {}", ex.getMessage());
            return new byte[0];
        }
    }

    @Async
    public void refreshDmOnce() {
        if (!dmRefreshed.compareAndSet(false, true)) {
            return;
        }
        syncDm(LocalDate.now(clock));
    }

    public void syncDm(LocalDate today) {
        tracked("dm", () -> {
            String page = safeText(DM_PAGE);
            if (page.isBlank()) {
                return 0;
            }
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (DiscoveredPaper paper : parser.discoverDmPapers(page)) {
                if (catalogs.size() >= 6) {
                    break;
                }
                String base = trimUrl(paper.officialUrl());
                ParsedCatalog parsed = parser.parsePublitas(
                        paper,
                        safeText(base + "data.json"),
                        safeText(base + "spreads.json"),
                        DM_IMAGE_SIZES);
                DiscoveredPaper kept = new DiscoveredPaper(
                        "dm",
                        paper.title(),
                        paper.officialUrl(),
                        parsed.paper().pdfUrl(),
                        paper.sourceKey(),
                        paper.validFrom() != null ? paper.validFrom() : parsed.paper().validFrom(),
                        paper.validTo() != null ? paper.validTo() : parsed.paper().validTo());
                List<ParsedProduct> products = new ArrayList<>();
                for (ParsedPage spreadPage : parsed.pages()) {
                    String hotspots = safeText(base + "page/" + spreadPage.pageNumber() + "/hotspots_data.json");
                    products.addAll(parser.dmProducts(hotspots, spreadPage.pageNumber(), spreadPage.text()));
                }
                ParsedCatalog catalog = extractors.forStore("dm").fillProducts(
                        new ParsedCatalog(kept, parsed.pages(), products));
                if (!keepCatalog(catalog, today)) {
                    continue;
                }
                catalogs.add(catalog);
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("dm", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    @Async
    public void refreshMetroOnce() {
        if (!metroRefreshed.compareAndSet(false, true)) {
            return;
        }
        syncMetro(LocalDate.now(clock));
    }

    public void syncMetro(LocalDate today) {
        tracked("metro", () -> {
            String feed = safeText(METRO_FEED);
            if (feed.isBlank()) {
                return 0;
            }
            List<ParsedCatalog> catalogs = new ArrayList<>();
            FlyerProductExtractor extractor = extractors.forStore("metro");
            for (DiscoveredPaper paper : parser.discoverMetroPapers(feed, today)) {
                if (catalogs.size() >= METRO_MAX_CATALOGS) {
                    break;
                }
                String base = trimUrl(paper.officialUrl());
                ParsedCatalog catalog = extractor.fillProducts(parser.parsePublitas(
                        paper,
                        safeText(base + "data.json"),
                        safeText(base + "spreads.json"),
                        METRO_IMAGE_SIZES));
                if (!keepCatalog(catalog, today)) {
                    continue;
                }
                catalogs.add(catalog);
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("metro", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    @Async
    public void refreshRealOnce() {
        if (!realRefreshed.compareAndSet(false, true)) {
            return;
        }
        syncReal(LocalDate.now(clock));
    }

    public void syncReal(LocalDate today) {
        tracked("real", () -> {
            String html = safeText(REAL_PAGE);
            if (html.isBlank()) {
                return 0;
            }
            List<ParsedCatalog> catalogs = new ArrayList<>();
            FlyerProductExtractor extractor = extractors.forStore("real");
            for (DiscoveredPaper paper : parser.discoverRealPapers(html, today)) {
                if (catalogs.size() >= REAL_MAX_CATALOGS) {
                    break;
                }
                byte[] pdf = safeBytes(paper.pdfUrl(), REAL_PAGE);
                FlyerPdfExtractor.ExtractedDocument extracted =
                        pdfExtractor.extractDocument(pdf, extractor, REAL_MAX_PDF_PAGES);
                List<ParsedPage> pages = extracted == null || extracted.pages() == null
                        ? List.of()
                        : extracted.pages();
                List<ParsedProduct> products = new ArrayList<>();
                if (extracted != null && extracted.products() != null) {
                    products.addAll(extracted.products());
                }
                if (products.isEmpty()) {
                    ReadLeaflet read = realProductsFromImages(pdf, pages, extractor);
                    pages = read.pages();
                    products.addAll(read.products());
                }
                ParsedCatalog catalog = extractor.fillProducts(new ParsedCatalog(paper, pages, products));
                if (!keepCatalog(catalog, today)) {
                    continue;
                }
                catalogs.add(catalog);
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("real", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    private record ReadLeaflet(List<ParsedPage> pages, List<ParsedProduct> products) {
    }

    private ReadLeaflet realProductsFromImages(
            byte[] pdf, List<ParsedPage> pages, FlyerProductExtractor extractor) {
        if (pdf == null || pdf.length == 0 || pages == null) {
            return new ReadLeaflet(pages == null ? List.of() : pages, List.of());
        }
        List<ParsedPage> readPages = new ArrayList<>();
        List<ParsedProduct> products = new ArrayList<>();
        for (ParsedPage page : pages) {
            if (products.size() >= 640) {
                readPages.add(page);
                continue;
            }
            byte[] png = pdfExtractor.renderPagePng(pdf, page.pageNumber());
            if (png == null || png.length == 0) {
                readPages.add(page);
                continue;
            }
            List<ParsedProduct> pageProducts =
                    extractor.extractFromLayout(coopPageOcr.read(png), page.pageNumber());
            products.addAll(pageProducts);
            String text = pageProducts.isEmpty() ? page.text() : joinProductNames(pageProducts);
            readPages.add(new ParsedPage(page.pageNumber(), page.imageUrl(), text));
        }
        return new ReadLeaflet(readPages, products);
    }

    @Async
    public void refreshCbaOnce() {
        if (!cbaRefreshed.compareAndSet(false, true)) {
            return;
        }
        syncCba(LocalDate.now(clock));
    }

    public void syncCba(LocalDate today) {
        tracked("cba", () -> {
            String offers = safeText(CBA_OFFERS);
            String home = safeText(CBA_HOME);
            if (offers.isBlank() && home.isBlank()) {
                return 0;
            }
            List<ParsedCatalog> catalogs = new ArrayList<>();
            FlyerProductExtractor extractor = extractors.forStore("cba");
            ParsedCatalog featured = parser.parseCbaFeatured(home, today);
            if (keepCatalog(featured, today)) {
                catalogs.add(featured);
            }
            for (DiscoveredPaper poster : parser.discoverCbaPosters(offers, today)) {
                if (catalogs.size() >= CBA_MAX_CATALOGS) {
                    break;
                }
                String image = poster.pdfUrl();
                byte[] bytes = safeBytes(image, CBA_OFFERS);
                List<ParsedProduct> products = bytes.length == 0
                        ? List.of()
                        : extractor.extractFromLayout(coopPageOcr.read(bytes), 1);
                DiscoveredPaper paper = new DiscoveredPaper(
                        "cba",
                        poster.title(),
                        poster.officialUrl(),
                        null,
                        poster.sourceKey(),
                        poster.validFrom(),
                        poster.validTo());
                ParsedCatalog catalog = extractor.fillProducts(new ParsedCatalog(
                        paper,
                        List.of(new ParsedPage(1, image, "")),
                        products));
                if (keepCatalog(catalog, today)) {
                    catalogs.add(catalog);
                }
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("cba", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    @Async
    public void refreshMediaMarktOnce() {
        if (!mediaMarktRefreshed.compareAndSet(false, true)) {
            return;
        }
        syncMediaMarkt(LocalDate.now(clock));
    }

    public void syncMediaMarkt(LocalDate today) {
        tracked("mediamarkt", () -> {
            String overview = safeText(MEDIA_MARKT_OFFERS);
            if (overview.isBlank()) {
                return 0;
            }
            List<ParsedCatalog> catalogs = new ArrayList<>();
            for (DiscoveredPaper paper : parser.discoverMediaMarktPapers(overview, today)) {
                if (catalogs.size() >= MEDIA_MARKT_MAX_CATALOGS) {
                    break;
                }
                String image = paper.pdfUrl();
                if (image == null || image.isBlank()) {
                    continue;
                }
                List<ParsedProduct> products = parser.mediaMarktProducts(safeText(paper.officialUrl()), 1);
                List<ParsedPage> pages = new ArrayList<>();
                for (ParsedProduct product : products) {
                    if (product.imageUrl() == null || product.imageUrl().isBlank()) {
                        continue;
                    }
                    pages.add(new ParsedPage(product.pageNumber(), product.imageUrl(), ""));
                }
                if (pages.isEmpty()) {
                    pages = List.of(new ParsedPage(1, image, ""));
                }
                DiscoveredPaper saved = new DiscoveredPaper(
                        "mediamarkt",
                        paper.title(),
                        paper.officialUrl(),
                        null,
                        paper.sourceKey(),
                        paper.validFrom(),
                        paper.validTo());
                ParsedCatalog catalog = new ParsedCatalog(saved, pages, products);
                if (keepCatalog(catalog, today)) {
                    catalogs.add(catalog);
                }
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("mediamarkt", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    private ParsedCatalog withLidlPdfProducts(ParsedCatalog catalog, FlyerProductExtractor extractor) {
        byte[] pdf = safeBytes(catalog.paper().pdfUrl(), "https://www.lidl.hu/");
        if (pdf == null || pdf.length == 0) {
            return catalog;
        }
        FlyerPdfExtractor.ExtractedDocument extracted =
                pdfExtractor.extractDocument(pdf, extractor, LIDL_MAX_PDF_PAGES);
        Map<Integer, String> pdfText = new java.util.HashMap<>();
        for (ParsedPage page : extracted.pages()) {
            if (page.text() != null && !page.text().isBlank()) {
                pdfText.put(page.pageNumber(), page.text());
            }
        }
        if (pdfText.isEmpty() && extracted.products().isEmpty()) {
            return catalog;
        }
        List<ParsedPage> pages = new ArrayList<>();
        for (ParsedPage page : catalog.pages()) {
            pages.add(new ParsedPage(
                    page.pageNumber(),
                    page.imageUrl(),
                    pdfText.getOrDefault(page.pageNumber(), page.text())));
        }
        List<ParsedProduct> products = extracted.products().isEmpty()
                ? catalog.products()
                : extracted.products();
        return new ParsedCatalog(catalog.paper(), pages, products);
    }

    public void syncCoop(LocalDate today) {
        tracked("coop", () -> {
            String html = safeText("https://www.coop.hu/ajanlatkereso/");
            List<ParsedCatalog> discovered = parser.parseCoopFlyers(html, today);
            List<ParsedCatalog> catalogs = new ArrayList<>();
            FlyerProductExtractor extractor = extractors.forStore("coop");
            for (ParsedCatalog leaflet : discovered) {
                String base = trimUrl(leaflet.paper().officialUrl());
                ParsedCatalog catalog = parser.parsePublitas(
                        leaflet.paper(),
                        safeText(base + "data.json"),
                        safeText(base + "spreads.json"),
                        List.of("at1200", "at1000", "at1600", "at800", "at600"));
                if (catalog.pages().isEmpty()) {
                    log.warn("Coop catalog has no pages: {}", leaflet.paper().sourceKey());
                    continue;
                }
                catalog = extractor.fillProducts(catalog);
                if (catalog.products().isEmpty()) {
                    catalog = extractor.fillProducts(withCoopOcrProducts(catalog, extractor));
                }
                if (keepCatalog(catalog, today)) {
                    catalogs.add(catalog);
                }
            }
            if (!catalogs.isEmpty()) {
                flyerPersistenceService.replaceStore("coop", catalogs, LocalDateTime.now(clock));
            }
            return productCount(catalogs);
        });
    }

    private ParsedCatalog withCoopOcrProducts(ParsedCatalog catalog, FlyerProductExtractor extractor) {
        List<ParsedPage> pages = new ArrayList<>();
        List<ParsedProduct> products = new ArrayList<>();
        for (ParsedPage page : catalog.pages()) {
            byte[] image = page.imageUrl() == null
                    ? new byte[0]
                    : safeBytes(page.imageUrl(), catalog.paper().officialUrl());
            List<TextRun> runs = image.length == 0 ? List.of() : coopPageOcr.read(image);
            List<ParsedProduct> pageProducts = extractor.extractFromLayout(runs, page.pageNumber());
            if (pageProducts.isEmpty()) {
                pages.add(page);
                continue;
            }
            pages.add(new ParsedPage(page.pageNumber(), page.imageUrl(), joinProductNames(pageProducts)));
            products.addAll(pageProducts);
        }
        return new ParsedCatalog(catalog.paper(), pages, products);
    }

    private static String joinProductNames(List<ParsedProduct> products) {
        StringBuilder text = new StringBuilder();
        for (ParsedProduct product : products) {
            if (product == null || product.name() == null || product.name().isBlank()) {
                continue;
            }
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(product.name().trim());
        }
        return text.toString();
    }

    // --- Coop reread ---
    public boolean beginCoopReread(Flyer flyer) {
        if (flyer == null || flyer.getId() == null || !"coop".equals(flyer.getStore())) {
            return false;
        }
        if (Integer.valueOf(COOP_READ_GENERATION).equals(coopReadApplied.get(flyer.getId()))) {
            return false;
        }
        if (!coopNamesNeedReread(flyer)) {
            coopReadApplied.put(flyer.getId(), COOP_READ_GENERATION);
            return false;
        }
        return coopRereadQueued.add(flyer.getId());
    }

    @Async
    public void rereadCoopAsync(Long id) {
        try {
            Flyer flyer = flyerPersistenceService.loadWithPages(id);
            if (flyer != null) {
                repairSplitCoopProducts(flyer);
            }
        } catch (RuntimeException e) {
            log.warn("Coop reread failed for {}: {}", id, e.getMessage());
        } finally {
            if (id != null && !Integer.valueOf(COOP_READ_GENERATION).equals(coopReadApplied.get(id))) {
                coopRereadQueued.remove(id);
            }
        }
    }

    public boolean repairSplitCoopProducts(Flyer flyer) {
        if (flyer == null || flyer.getId() == null || !"coop".equals(flyer.getStore())) {
            return false;
        }
        if (Integer.valueOf(COOP_READ_GENERATION).equals(coopReadApplied.get(flyer.getId()))) {
            return false;
        }
        if (!coopNamesNeedReread(flyer)) {
            coopReadApplied.put(flyer.getId(), COOP_READ_GENERATION);
            return false;
        }
        try {
            FlyerProductExtractor extractor = extractors.forStore("coop");
            List<ParsedProduct> products = new ArrayList<>();
            boolean readAPage = false;
            List<FlyerPage> pages = flyer.getPages() == null ? List.of() : flyer.getPages();
            for (FlyerPage page : pages) {
                byte[] image = page.getImageUrl() == null
                        ? new byte[0]
                        : safeBytes(page.getImageUrl(), flyer.getOfficialUrl());
                List<TextRun> runs = image.length == 0 ? List.of() : coopPageOcr.read(image);
                List<ParsedProduct> pageProducts = extractor.extractFromLayout(runs, page.getPageNumber());
                if (pageProducts.isEmpty()) {
                    products.addAll(storedProducts(flyer, page.getPageNumber()));
                    continue;
                }
                readAPage = true;
                page.setPageText(joinProductNames(pageProducts));
                products.addAll(pageProducts);
            }
            if (!readAPage || mostlySingleWords(products)) {
                log.warn("Coop flyer {} stayed split after reading its pages", flyer.getTitle());
                return false;
            }
            flyer.getProducts().clear();
            for (ParsedProduct product : products) {
                FlyerProduct entity = new FlyerProduct();
                entity.setPageNumber(product.pageNumber());
                entity.setName(limit(product.name(), 500));
                entity.setImageUrl(limit(product.imageUrl(), 2000));
                flyer.addProduct(entity);
            }
            flyerRepository.save(flyer);
            coopReadApplied.put(flyer.getId(), COOP_READ_GENERATION);
            log.info("Rejoined Coop flyer {} into {} products", flyer.getTitle(), products.size());
            return true;
        } catch (RuntimeException e) {
            log.warn("Coop product rejoin failed for {}: {}", flyer.getTitle(), e.getMessage());
            return false;
        }
    }

    private static boolean coopNamesNeedReread(Flyer flyer) {
        if (coopNamesAreSplitWords(flyer)) {
            return true;
        }
        if (flyer.getProducts() == null) {
            return false;
        }
        for (FlyerProduct product : flyer.getProducts()) {
            String name = product.getName();
            if (name == null || name.isBlank()) {
                continue;
            }
            String key = HungarianText.normalize(name);
            boolean singleWord = !name.trim().contains(" ");
            if (CoopFlyerExtractor.savedNameNeedsReread(name)
                    || key.contains("meggyes")
                    || key.contains("doux")
                    || key.contains("fortuna")
                    || key.equals("sertes boros")
                    || (key.contains("milka") && key.contains("sport"))
                    || (key.contains("felsocomb") && key.contains("pulyka")
                            && key.indexOf("felsocomb") < key.indexOf("pulyka"))
                    || key.contains("pultban")
                    || key.contains("kiszerel")
                    || key.contains("ft/")
                    || key.contains("felzsiros")
                    || key.contains("fekunt")
                    || key.contains("fekint")
                    || key.contains("tokehus")
                    || key.contains("matric")
                    || key.contains("pidk")
                    || key.contains("tobbet")
                    || key.contains("ervenyes")
                    || key.equals("hot-dog")
                    || key.equals("hot-dogkolbasz")
                    || key.equals("jogos")
                    || key.equals("etel")
                    || key.equals("panni")
                    || (singleWord && name.equals(name.toUpperCase(java.util.Locale.ROOT)))) {
                return true;
            }
        }
        return false;
    }

    private static List<ParsedProduct> storedProducts(Flyer flyer, int pageNumber) {
        if (flyer.getProducts() == null) {
            return List.of();
        }
        List<ParsedProduct> kept = new ArrayList<>();
        for (FlyerProduct product : flyer.getProducts()) {
            if (product.getPageNumber() == pageNumber && product.getName() != null && !product.getName().isBlank()) {
                kept.add(new ParsedProduct(product.getName(), product.getPageNumber(), product.getImageUrl()));
            }
        }
        return kept;
    }

    private static boolean mostlySingleWords(List<ParsedProduct> products) {
        if (products.size() < 8) {
            return false;
        }
        long singles = products.stream()
                .filter(product -> product.name() != null && product.name().trim().split("\\s+").length == 1)
                .count();
        return singles * 5 >= products.size() * 3;
    }

    private static boolean coopNamesAreSplitWords(Flyer flyer) {
        if (!"coop".equals(flyer.getStore()) || flyer.getProducts() == null || flyer.getProducts().size() < 8) {
            return false;
        }
        long singles = flyer.getProducts().stream()
                .filter(product -> product.getName() != null && product.getName().trim().split("\\s+").length == 1)
                .count();
        return singles * 5 >= flyer.getProducts().size() * 3;
    }

    private static boolean keepCatalogPaper(DiscoveredPaper paper, LocalDate today) {
        if (paper == null) {
            return false;
        }
        return FlyerCatalogParser.isCurrentOrUpcoming(paper.validFrom(), paper.validTo(), today);
    }

    public boolean isStale(LocalDateTime now) {
        if (syncing.get()) {
            return false;
        }
        List<Flyer> flyers = flyerRepository.findAll();
        if (flyers.isEmpty()) {
            return true;
        }
        boolean aged = flyers.stream()
                .map(Flyer::getLastSynced)
                .min(LocalDateTime::compareTo)
                .map(synced -> synced.isBefore(now.minusHours(12)))
                .orElse(true);
        if (aged) {
            return true;
        }
        if (missingCoreCatalogs(flyers, now.toLocalDate())) {
            return true;
        }
        if (lastLayoutRetryAt != null && lastLayoutRetryAt.isAfter(now.minusMinutes(30))) {
            return false;
        }
        return flyers.stream().anyMatch(FlyerSyncService::publitasPagesMissingImages)
                || flyers.stream().anyMatch(FlyerSyncService::aldiPagesMissingProducts)
                || flyers.stream().anyMatch(FlyerSyncService::coopCatalogIsCoverOnly)
                || flyers.stream().anyMatch(FlyerSyncService::coopPagesMissingProducts)
                || flyers.stream().anyMatch(FlyerSyncService::coopNamesAreSplitWords)
                || pendingLayoutResync();
    }

    public boolean layoutCurrent(Flyer flyer) {
        return flyer != null
                && flyer.getId() != null
                && usesPdfLayout(flyer.getStore())
                && Integer.valueOf(PRODUCT_PARSER_GENERATION).equals(layoutApplied.get(flyer.getId()));
    }

    public boolean offerLayoutRefresh(Flyer flyer) {
        if (flyer == null || flyer.getId() == null || layoutCurrent(flyer) || !usesPdfLayout(flyer.getStore())) {
            return false;
        }
        return layoutQueued.add(flyer.getId());
    }

    @Async
    public void refreshStoredLayoutAsync(Long id) {
        try {
            Flyer flyer = flyerPersistenceService.loadWithPages(id);
            if (flyer != null) {
                refreshStoredLayout(flyer);
            }
        } catch (RuntimeException e) {
            log.warn("Flyer layout refresh failed for {}: {}", id, e.getMessage());
        } finally {
            if (id != null) {
                layoutQueued.remove(id);
            }
        }
    }

    public boolean refreshStoredLayout(Flyer flyer) {
        if (flyer == null || !usesPdfLayout(flyer.getStore())) {
            return false;
        }
        Long id = flyer.getId();
        if (id != null && Integer.valueOf(PRODUCT_PARSER_GENERATION).equals(layoutApplied.get(id))) {
            return true;
        }
        byte[] pdf = downloadFlyerPdf(flyer);
        if (pdf.length == 0) {
            return false;
        }
        FlyerProductExtractor extractor = extractors.forStore(flyer.getStore());
        FlyerPdfExtractor.ExtractedDocument extracted = "lidl".equals(flyer.getStore())
                ? pdfExtractor.extractDocument(pdf, extractor, LIDL_MAX_PDF_PAGES)
                : pdfExtractor.extractDocument(pdf, extractor);
        if (extracted.pages().isEmpty()) {
            return false;
        }
        List<ParsedProduct> products = new ArrayList<>(extracted.products());
        if (products.isEmpty()) {
            for (ParsedPage page : extracted.pages()) {
                products.addAll(extractor.extractFromPageText(page.text(), page.pageNumber()));
            }
        }
        if (products.isEmpty()) {
            return false;
        }
        Map<Integer, String> texts = new java.util.HashMap<>();
        for (ParsedPage page : extracted.pages()) {
            texts.put(page.pageNumber(), page.text());
        }
        if (flyer.getPages() != null) {
            for (FlyerPage page : flyer.getPages()) {
                String text = texts.get(page.getPageNumber());
                if (text != null && !text.isBlank()) {
                    page.setPageText(text);
                }
            }
        }
        flyer.getProducts().clear();
        for (ParsedProduct product : products) {
            FlyerProduct entity = new FlyerProduct();
            entity.setPageNumber(product.pageNumber());
            entity.setName(limit(product.name(), 500));
            entity.setImageUrl(limit(product.imageUrl(), 2000));
            flyer.addProduct(entity);
        }
        flyerRepository.save(flyer);
        if (id != null) {
            layoutApplied.put(id, PRODUCT_PARSER_GENERATION);
        }
        log.info("Re-extracted {} flyer {} with {} products", flyer.getStore(), flyer.getTitle(), products.size());
        return true;
    }

    private boolean pendingLayoutResync() {
        if (!layoutLooksWrong()) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        return lastLayoutRetryAt == null || lastLayoutRetryAt.isBefore(now.minusMinutes(15));
    }

    private boolean layoutLooksWrong() {
        return tescoProductsLookWrong() || sparProductsLookWrong()
                || aldiProductsLookWrong() || pennyProductsLookWrong();
    }

    private static boolean missingCoreCatalogs(List<Flyer> flyers, LocalDate today) {
        return flyers.stream().noneMatch(flyer -> "spar".equals(flyer.getStore()))
                || missingWeeklySpar(flyers, today)
                || flyers.stream().noneMatch(FlyerSyncService::isPennyReweFlyer)
                || flyers.stream().noneMatch(flyer -> "tesco".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "auchan".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "coop".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "lidl".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "rossmann".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "dm".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "metro".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "real".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "cba".equals(flyer.getStore()))
                || flyers.stream().noneMatch(flyer -> "mediamarkt".equals(flyer.getStore()));
    }

    private static boolean missingWeeklySpar(List<Flyer> flyers, LocalDate today) {
        LocalDate thursday = today.with(DayOfWeek.THURSDAY);
        if (thursday.isAfter(today)) {
            thursday = thursday.minusWeeks(1);
        }
        String date = thursday.toString();
        return flyers.stream().noneMatch(flyer -> ("spar:spar:" + date).equals(flyer.getSourceKey()))
                || flyers.stream().noneMatch(flyer -> ("spar:interspar:" + date).equals(flyer.getSourceKey()))
                || flyers.stream().noneMatch(flyer -> ("spar:spar-market:" + date).equals(flyer.getSourceKey()));
    }

    private ParsedCatalog withAldiLayoutProducts(ParsedCatalog catalog) {
        byte[] pdf = safeBytes(catalog.paper().pdfUrl(), catalog.paper().officialUrl());
        if (pdf == null || pdf.length == 0) {
            return catalog;
        }
        FlyerProductExtractor extractor = extractors.forStore("aldi");
        FlyerPdfExtractor.ExtractedDocument extracted = pdfExtractor.extractDocument(pdf, extractor);
        if (extracted.products().isEmpty()) {
            return catalog;
        }
        return new ParsedCatalog(catalog.paper(), catalog.pages(), extracted.products());
    }

    private ParsedCatalog tescoWithProducts(ParsedCatalog catalog) {
        byte[] pdf = safeBytes(catalog.paper().pdfUrl(), catalog.paper().officialUrl());
        if (pdf.length == 0) {
            return catalog;
        }
        FlyerProductExtractor extractor = extractors.forStore("tesco");
        FlyerPdfExtractor.ExtractedDocument extracted = pdfExtractor.extractDocument(pdf, extractor);
        if (extracted.pages().isEmpty()) {
            return catalog;
        }
        Map<Integer, String> images = new java.util.HashMap<>();
        for (ParsedPage page : catalog.pages()) {
            images.put(page.pageNumber(), page.imageUrl());
        }
        List<ParsedPage> pages = new ArrayList<>();
        for (ParsedPage page : extracted.pages()) {
            String image = images.getOrDefault(page.pageNumber(), page.imageUrl());
            pages.add(new ParsedPage(page.pageNumber(), image, page.text()));
        }
        List<ParsedProduct> products = new ArrayList<>(extracted.products());
        if (products.isEmpty()) {
            for (ParsedPage page : pages) {
                products.addAll(extractor.extractFromPageText(page.text(), page.pageNumber()));
            }
        }
        return new ParsedCatalog(catalog.paper(), pages, products);
    }

    private byte[] downloadFlyerPdf(Flyer flyer) {
        if ("spar".equals(flyer.getStore())) {
            LinkedHashSet<String> urls = new LinkedHashSet<>();
            if (flyer.getPdfUrl() != null && !flyer.getPdfUrl().isBlank()) {
                urls.add(flyer.getPdfUrl());
            }
            if (flyer.getValidFrom() != null) {
                urls.addAll(parser.sparPdfCandidates(sparBrandFromSourceKey(flyer.getSourceKey()), flyer.getValidFrom()));
            }
            for (String url : urls) {
                byte[] bytes = safeBytes(url, sparPdfReferer());
                if (bytes.length > 0) {
                    return bytes;
                }
            }
            return new byte[0];
        }
        if ("auchan".equals(flyer.getStore())) {
            return safeBytes(flyer.getPdfUrl(), "https://auchan.hu/");
        }
        return safeBytes(flyer.getPdfUrl(), flyer.getOfficialUrl());
    }

    private static boolean usesPdfLayout(String store) {
        return "spar".equals(store) || "tesco".equals(store) || "aldi".equals(store) || "lidl".equals(store);
    }

    private static String sparBrandFromSourceKey(String sourceKey) {
        if (sourceKey == null) {
            return "spar";
        }
        String[] parts = sourceKey.split(":");
        if (parts.length >= 2 && !parts[1].isBlank()) {
            return parts[1];
        }
        return "spar";
    }

    private ParsedCatalog extractSparCatalog(DiscoveredPaper paper) {
        SparPdf pdf = downloadSparPdf(paper);
        if (pdf.bytes().length == 0) {
            return null;
        }
        FlyerProductExtractor extractor = extractors.forStore("spar");
        FlyerPdfExtractor.ExtractedDocument extracted = pdfExtractor.extractDocument(pdf.bytes(), extractor);
        if (extracted.pages().isEmpty()) {
            log.warn("SPAR PDF extract failed for {} ({} bytes)", paper.title(), pdf.bytes().length);
            return null;
        }
        List<ParsedPage> pages = extracted.pages();
        List<ParsedProduct> products = new ArrayList<>(extracted.products());
        if (products.isEmpty()) {
            for (ParsedPage page : pages) {
                products.addAll(extractor.extractFromPageText(page.text(), page.pageNumber()));
            }
        }
        DiscoveredPaper resolved = new DiscoveredPaper(
                paper.store(),
                paper.title(),
                paper.officialUrl(),
                pdf.url(),
                paper.sourceKey(),
                paper.validFrom(),
                paper.validTo()
        );
        return new ParsedCatalog(resolved, pages, products);
    }

    private SparPdf downloadSparPdf(DiscoveredPaper paper) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        if (paper.pdfUrl() != null && !paper.pdfUrl().isBlank()) {
            urls.add(paper.pdfUrl());
        }
        urls.addAll(parser.sparPdfCandidates(FlyerCatalogParser.sparBrandOf(paper), paper.validFrom()));
        String referer = sparPdfReferer();
        for (String url : urls) {
            byte[] bytes = safeBytes(url, referer);
            if (bytes.length > 0) {
                return new SparPdf(url, bytes);
            }
        }
        log.warn("SPAR PDF missing for {} ({})", paper.title(), paper.officialUrl());
        return new SparPdf(paper.pdfUrl(), new byte[0]);
    }

    private static String sparPdfReferer() {
        return "https://www.spar.hu/ajanlatok";
    }

    private record SparPdf(String url, byte[] bytes) {
    }

    private static boolean lidlStartsLater(ParsedCatalog catalog, LocalDate today) {
        LocalDate from = catalog.paper().validFrom();
        return today != null && from != null && from.isAfter(today);
    }

    private static boolean keepCatalog(ParsedCatalog catalog, LocalDate today) {
        if (catalog == null || catalog.pages() == null || catalog.pages().isEmpty()) {
            return false;
        }
        return FlyerCatalogParser.isCurrentOrUpcoming(
                catalog.paper().validFrom(), catalog.paper().validTo(), today);
    }

    private ParsedCatalog withPennyPageTexts(ParsedCatalog catalog, String indexHtml) {
        FlyerProductExtractor extractor = extractors.forStore("penny");
        List<String> paragraphs = parser.extractPennyParagraphs(indexHtml);
        String base = trimUrl(catalog.paper().officialUrl());
        List<ParsedPage> pages = new ArrayList<>();
        List<ParsedProduct> products = new ArrayList<>();
        for (ParsedPage page : catalog.pages()) {
            String text = page.pageNumber() <= paragraphs.size()
                    ? paragraphs.get(page.pageNumber() - 1)
                    : "";
            if (text.isBlank() && page.pageNumber() > 1) {
                String html = safeText(base + parser.pennyPageRelPath(indexHtml, page.pageNumber()));
                List<String> remote = parser.extractPennyParagraphs(html);
                if (page.pageNumber() <= remote.size()) {
                    text = remote.get(page.pageNumber() - 1);
                } else if (!remote.isEmpty()) {
                    text = remote.getFirst();
                } else {
                    text = parser.extractPennyPageText(html);
                }
            }
            if (text.isBlank()) {
                text = page.text() == null ? "" : page.text();
            }
            pages.add(new ParsedPage(page.pageNumber(), page.imageUrl(), text));
            products.addAll(extractor.extractFromPageText(text, page.pageNumber()));
        }
        if (products.isEmpty()) {
            products.addAll(catalog.products());
        }
        return new ParsedCatalog(catalog.paper(), pages, products);
    }

    private boolean tescoProductsLookWrong() {
        return flyerRepository.findProductNamesByStore("tesco").stream().anyMatch(name ->
                HungarianText.contains(name, "töltsd")
                        || HungarianText.contains(name, "appot")
                        || HungarianText.contains(name, "többféle")
                        || HungarianText.contains(name, "olcsóbb")
                        || FlyerCatalogParser.isSloganName(name)
                        || FlyerCatalogParser.isWeakProductName(name));
    }

    private boolean sparProductsLookWrong() {
        return flyerRepository.findProductNamesByStore("spar").stream().anyMatch(name ->
                HungarianText.contains(name, "csont nélkül")
                        || HungarianText.contains(name, "kiszolgálópult")
                        || HungarianText.contains(name, "spórolás")
                        || HungarianText.contains(name, "kiszerelésben is")
                        || HungarianText.contains(name, "töltőtömeg")
                        || HungarianText.contains(name, "először")
                        || FlyerCatalogParser.isSloganName(name)
                        || FlyerCatalogParser.isWeakProductName(name)
                        || (name != null && name.trim().endsWith("(")));
    }

    private boolean aldiProductsLookWrong() {
        return flyerRepository.findProductNamesByStore("aldi").stream().anyMatch(name ->
                HungarianText.contains(name, "frisscsirke")
                        || FlyerCatalogParser.isSloganName(name)
                        || FlyerCatalogParser.isWeakProductName(name));
    }

    private boolean pennyProductsLookWrong() {
        return flyerRepository.findProductNamesByStore("penny").stream().anyMatch(name ->
                name != null && (name.matches("(?i)^\\d+\\s*x\\s+.*")
                        || (HungarianText.contains(name, "fokhagyma") && HungarianText.contains(name, "kelbimbó"))
                        || HungarianText.contains(name, "nálunk")
                        || HungarianText.contains(name, "sehova")
                        || FlyerCatalogParser.isSloganName(name)
                        || FlyerCatalogParser.isWeakProductName(name)));
    }

    private boolean recentlySynced(String store) {
        LocalDateTime cutoff = LocalDateTime.now(clock).minusHours(12);
        return flyerRepository.findAll().stream()
                .filter(flyer -> store.equals(flyer.getStore()))
                .map(Flyer::getLastSynced)
                .anyMatch(synced -> synced != null && !synced.isBefore(cutoff));
    }

    private static boolean isPennyReweFlyer(Flyer flyer) {
        return "penny".equals(flyer.getStore()) && FlyerCatalogParser.isPennyReweUrl(flyer.getOfficialUrl());
    }

    private static boolean coopCatalogIsCoverOnly(Flyer flyer) {
        if (!"coop".equals(flyer.getStore()) || flyer.getPages() == null) {
            return false;
        }
        return flyer.getPages().size() < 2;
    }

    private static boolean coopPagesMissingProducts(Flyer flyer) {
        if (!"coop".equals(flyer.getStore()) || flyer.getPages() == null || flyer.getPages().size() < 2) {
            return false;
        }
        return flyer.getProducts() == null || flyer.getProducts().isEmpty();
    }

    private static boolean aldiPagesMissingProducts(Flyer flyer) {
        if (!"aldi".equals(flyer.getStore())) {
            return false;
        }
        boolean hasPages = flyer.getPages() != null && !flyer.getPages().isEmpty();
        boolean hasProducts = flyer.getProducts() != null && !flyer.getProducts().isEmpty();
        return hasPages && !hasProducts;
    }

    private static boolean publitasPagesMissingImages(Flyer flyer) {
        String url = flyer.getOfficialUrl();
        if (url == null || (!url.contains("szorolap") && !url.contains("publitas"))) {
            return false;
        }
        if (flyer.getPages() == null || flyer.getPages().isEmpty()) {
            return false;
        }
        return flyer.getPages().stream()
                .allMatch(page -> page.getImageUrl() == null || page.getImageUrl().isBlank());
    }

    private ParsedCatalog withPdfPages(ParsedCatalog catalog, FlyerProductExtractor extractor) {
        List<ParsedPage> pages = pdfExtractor.extractPages(safeBytes(catalog.paper().pdfUrl()), extractor);
        return new ParsedCatalog(catalog.paper(), pages, catalog.products());
    }

    private String safeText(String url) {
        if (!FlyerUrlPolicy.isAllowed(url)) {
            return "";
        }
        try {
            return httpClient.getText(url);
        } catch (Exception e) {
            log.debug("Flyer fetch failed for {}: {}", url, e.getMessage());
            return "";
        }
    }

    private String safePostJson(String url, String body) {
        if (!FlyerUrlPolicy.isAllowed(url)) {
            return "";
        }
        try {
            return httpClient.postJson(url, body);
        } catch (Exception e) {
            log.debug("Flyer POST failed for {}: {}", url, e.getMessage());
            return "";
        }
    }

    private byte[] safeBytes(String url) {
        return safeBytes(url, null);
    }

    private byte[] safeBytes(String url, String referer) {
        if (!FlyerUrlPolicy.isAllowed(url)) {
            return new byte[0];
        }
        try {
            return referer == null || referer.isBlank()
                    ? httpClient.getBytes(url)
                    : httpClient.getBytes(url, referer);
        } catch (Exception e) {
            log.debug("Flyer binary fetch failed for {}: {}", url, e.getMessage());
            return new byte[0];
        }
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String joinNames(List<ParsedProduct> products) {
        StringBuilder text = new StringBuilder();
        for (ParsedProduct product : products) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(product.name());
        }
        return text.toString();
    }

    private static String trimUrl(String url) {
        return url.endsWith("/") ? url : url + "/";
    }
}
