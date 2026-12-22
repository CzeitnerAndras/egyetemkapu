package com.egyetemkapu.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

@Component
public class FlyerCatalogParser {

    public record DiscoveredPaper(
            String store,
            String title,
            String officialUrl,
            String pdfUrl,
            String sourceKey,
            LocalDate validFrom,
            LocalDate validTo
    ) {
    }

    public record ParsedPage(int pageNumber, String imageUrl, String text) {
    }

    public record ParsedProduct(String name, int pageNumber, String imageUrl) {
    }

    public record TextRun(
            float x, float y, float width, float height, String text, String font, float fontSize) {

        public TextRun(float x, float y, float width, float height, String text) {
            this(x, y, width, height, text, "", 0f);
        }

        public float right() {
            return x + width;
        }

        public float bottom() {
            return y + height;
        }

        public float centerX() {
            return x + width / 2f;
        }

        float centerY() {
            return y + height / 2f;
        }
    }

    public record ParsedCatalog(
            DiscoveredPaper paper,
            List<ParsedPage> pages,
            List<ParsedProduct> products
    ) {
    }

    private static final Pattern ALDI_VIEWER = Pattern.compile(
            "https?://szorolap\\.aldi\\.hu/([a-zA-Z0-9_-]+)");
    private static final Pattern SPAR_PDF = Pattern.compile(
            "https?://(?:www\\.)?spar\\.hu(/content/dam/[^\"'\\s>]+\\.pdf)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPAR_PATH = Pattern.compile(
            "(/content/dam/sparhuwebsite/_flyers/[^\"'\\s>]+\\.pdf)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPAR_CATALOG = Pattern.compile(
            "https?://(?:www\\.)?spar\\.hu/ajanlatok/(spar|interspar|spar-market)/(\\d{6}-\\d+-[a-z0-9-]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPAR_CATALOG_PATH = Pattern.compile(
            "/ajanlatok/(spar|interspar|spar-market)/(\\d{6}-\\d+-[a-z0-9-]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PUBLITAS = Pattern.compile(
            "https://(?:(?:view(?:-private)?|cdn2?)\\.)?publitas\\.com/[^\"'\\s>]+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PENNY_VIEWER = Pattern.compile(
            "https://(?:szorolap\\.aldi\\.hu|(?:(?:view(?:-private)?|cdn2?)\\.)?publitas\\.com)/[^\"'\\s>]*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PENNY_PRODUCT = Pattern.compile(
            "(?is)<(?:h[1-4]|p|span|div)[^>]*>\\s*([^<]{3,120}?)\\s*</(?:h[1-4]|p|span|div)>\\s*"
                    + "[^<]{0,180}?(\\d[\\d\\s.]{0,8}\\s*Ft)");
    private static final Pattern COOP_SLIDE_IMAGE = Pattern.compile(
            "background-image:\\s*url\\('(https://www\\.coop\\.hu/wp-content/uploads/[^']+)'\\)");
    private static final Pattern COOP_TITLE = Pattern.compile("(?is)<h3 class=\"title\">\\s*([^<]+?)\\s*</h3>");
    private static final Pattern COOP_LEAFLET_FILE = Pattern.compile(
            "coop_([a-z0-9-]+)_szorolap_(\\d{8})-(\\d{4})\\.");
    private static final Pattern COOP_HUNGARIAN_DATE = Pattern.compile(
            "(\\d{4})\\.\\s*(\\p{L}+)\\s*(\\d{1,2})\\.");
    private static final Pattern AUCHAN_CATALOG = Pattern.compile(
            "https?://reklamujsag\\.auchan\\.hu/(?:online-katalogusok/)?(\\d{4}/[^/\"']+/([^/?#\"'\\s>]+))/?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AUCHAN_PAPER_GUID = Pattern.compile(
            "cdn\\.ipaper\\.io/iPaper/Papers/([0-9a-fA-F-]{36})",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ROSSMANN_OFFICIAL = Pattern.compile(
            "https://shop\\.rossmann\\.hu/magazin/([a-z0-9-]{1,40})/(\\d+)/?");
    private static final Pattern ROSSMANN_NAME_DATES = Pattern.compile(
            "(\\d{1,2})\\.(\\d{1,2})\\.?\\s*[-–]\\s*(\\d{1,2})\\.(\\d{1,2})");
    private static final Pattern ROSSMANN_PDF = Pattern.compile(
            "\"pdf\"\\s*:\\s*\"(https://storage\\.googleapis\\.com/magazin-prod/\\d{1,6}/[A-Za-z0-9]{6,80}\\.pdf)\"");
    private static final Pattern DM_PUBLICATION = Pattern.compile(
            "https://magazin\\.dm\\.hu/([a-z0-9][a-z0-9_-]{0,80})(?:/|[\"'\\s?#]|$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DM_SLUG_DATE = Pattern.compile("(20\\d{2}-\\d{2}-\\d{2})");
    private static final Pattern METRO_SLUG = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,120}$");
    private static final Pattern REAL_PDF_LINK = Pattern.compile(
            "(?is)<a\\s+href=\"([^\"]+\\.pdf)\"[^>]*class=\"[^\"]*promotion-pdf-download");
    private static final Pattern REAL_H3 = Pattern.compile("(?is)<h3[^>]*>\\s*([^<]{3,160}?)\\s*</h3>");
    private static final Pattern REAL_FILE_RANGE = Pattern.compile(
            "(?i)(januar|februar|marcius|aprilis|majus|junius|julius|augusztus|szeptember|oktober|november|december)"
                    + "[-_. ]+(\\d{1,2})[-_. ]+(\\d{1,2})");
    private static final Pattern REAL_UPLOAD_DATE = Pattern.compile("/(20\\d{2})/(\\d{2})/");
    private static final Pattern REAL_NUMERIC_MONTH = Pattern.compile("(?i)[_-](\\d{2})[_-](20\\d{2})");
    private static final Pattern REAL_MONTH_NAME = Pattern.compile(
            "(?i)(januar|februar|marcius|aprilis|majus|junius|julius|augusztus|szeptember|oktober|november|december)");
    private static final Pattern CBA_IMAGE = Pattern.compile(
            "https://(?:www\\.)?cba\\.hu/wp-content/uploads/(20\\d{2})/(\\d{2})/(CBA[^\\s\"'<>]+?\\.(?:jpe?g|png|webp))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CBA_THUMB = Pattern.compile("-\\d+x\\d+\\.(?:jpe?g|png|webp)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CBA_PRODUCT = Pattern.compile(
            "(?is)<img[^>]+src=\"(https://(?:www\\.)?cba\\.hu/wp-content/uploads/[^\"]+)\""
                    + "[\\s\\S]{0,5000}?woocommerce-loop-product__title\">\\s*([^<]+?)\\s*</h2>");
    private static final Pattern CBA_VALID = Pattern.compile(
            "Érvényes:\\s*(20\\d{2})\\.\\s*(\\d{1,2})\\.\\s*(\\d{1,2})\\s*-\\s*(?:(20\\d{2})\\.\\s*)?(\\d{1,2})\\.\\s*(\\d{1,2})");
    private static final Pattern MM_TEASER = Pattern.compile(
            "(?is)<p[^>]*>\\s*Érvényes:\\s*([^<]{8,80})</p>\\s*(?:</div>\\s*)*"
                    + "<a[^>]*href=\"(/hu/(?:campaign|promo-list)/[a-z0-9_-]+)\"[^>]*>\\s*"
                    + "<h3[^>]*>\\s*([^<]{2,140})\\s*</h3>");
    private static final Pattern MM_IMAGE = Pattern.compile(
            "https://cms-images\\.mmst\\.eu/[^\\s\"'<>]+?\\.(?:jpe?g|png|webp)");
    private static final Pattern MM_RANGE = Pattern.compile(
            "(20\\d{2})\\.\\s*(\\d{1,2})\\.\\s*(\\d{1,2})\\.?\\s*-\\s*(?:(20\\d{2})\\.\\s*)?(\\d{1,2})\\.\\s*(\\d{1,2})");
    private static final Pattern MM_PRODUCT = Pattern.compile("\"productName\":\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern MM_MEDIA_ID = Pattern.compile("Media:hu:(\\d+)");
    private static final Pattern MM_PRODUCT_IMAGE = Pattern.compile(
            "(?s)CofrMediaAssetsFeature:Media:hu:(\\d+)\".{0,600}?\"productMainImage\":\\{.{0,600}?\"link\":\"([^\"]+)\"");
    private static final Pattern MM_UNICODE = Pattern.compile("\\\\u([0-9a-fA-F]{4})");
    private static final Pattern DM_PRINTED_RANGE = Pattern.compile(
            "(?iu)(?:(20\\d{2})\\.\\s*)?"
                    + "(január|február|március|április|május|június|július|augusztus|szeptember|október|november|december)"
                    + "\\s+(\\d{1,2})\\.?\\s*[-–]\\s*"
                    + "(?:(január|február|március|április|május|június|július|augusztus|szeptember|október|november|december)\\s+)?"
                    + "(\\d{1,2})\\.?");
    private static final Pattern LIDL_FLYER = Pattern.compile(
            "(?is)<a\\s+href=\"(https://www\\.lidl\\.hu/l/hu/ujsag/[^\"?#]+)(?:\\?[^\"#]*)?\"[^>]*\\bid=\"flyer-([0-9a-fA-F-]{36})\"");
    private static final Pattern LIDL_TITLE = Pattern.compile(
            "(?is)<span\\s+class=\"flyer__title\">\\s*([^<]+?)\\s*</span>");
    private static final Pattern AUCHAN_PAGE_TOKEN = Pattern.compile(
            "token=([A-Za-z0-9_~.=-]+)(?:&token_ignore_params=(true|1))?&token_path=([^&\"']+Pages[^&\"']*)&expires=(\\d+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PRICE_TOKEN = Pattern.compile(
            "(?:\\d{1,3}(?:[ .]\\d{3})+|\\d{1,6})(?:[,]\\d{1,2})?\\s*(?:Ft(?:/[\\p{L}0-9]+)?|,-)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern WEIGHT_TOKEN = Pattern.compile(
            "(?i)\\d+[\\d.,]*\\s*(?:g|kg|dkg|ml|cl|dl|l)\\s*/\\s*(?:csomag|darab|doboz|db)");
    private static final Pattern WEIGHT_LINE = Pattern.compile(
            "(?iu)^(?:\\d+[\\d.,]*)?\\s*(?:g|kg|dkg|ml|cl|dl|l|db|darab|csomag|doboz|tekercs|lap|pack|adag|zsák|karton)(?:\\s*/\\s*\\p{L}+)?$");
    private static final Pattern ARTICLE_NUMBER = Pattern.compile("^\\d{5,8}$");
    private static final Pattern DISCLAIMER = Pattern.compile(
            "(?iu)(?:a\\s+)?term[eé]k\\s+a\\s+\\p{L}+\\s+áruházunkban\\s+nem\\s+kapható\\.?"
                    + "|%?\\s*penny\\s+kártya(?:\\s+nélkül)?"
                    + "|clubcard"
                    + "|bizalomkártya(?:\\s+nélkül)?"
                    + "|made with flippingbook"
                    + "|\\+?\\s*visszaváltási díj[:.\\d\\s]*");
    private static final Pattern JSON_LD = Pattern.compile(
            "(?is)<script[^>]+type=['\"]application/ld\\+json['\"][^>]*>(.*?)</script>");
    private static final Pattern ISO_DATE = Pattern.compile("20\\d{2}[-.]\\d{2}[-.]\\d{2}");
    private static final Pattern PENNY_REWE = Pattern.compile(
            "https?://files\\.rewe\\.co\\.at/PennyIntLeaflet/HU/(\\d{6}[A-Za-z0-9]*)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PENNY_WEEK_SPAN = Pattern.compile(
            "(?iu)(\\d{1,2})\\s*[-–]\\s*(\\d{1,2})\\.\\s*heti");
    private static final Pattern PENNY_PAGE_LINK = Pattern.compile(
            "class=\"internalLink\"[^>]*href=\"(?:\\./)?(\\d+)(?:-(\\d+))?/");
    private static final Pattern PENNY_TITLE = Pattern.compile("(?is)<title>(.*?)</title>");
    private static final Pattern PENNY_FB_TITLE = Pattern.compile("FBInit\\.TITLE\\s*=\\s*\"(.*?)\"");
    private static final Pattern PENNY_TEXT = Pattern.compile(
            "(?is)id=[\"']text-container[\"'][^>]*>(.*?)</div>");
    private static final Pattern HTML_ENTITY = Pattern.compile("&#(\\d+);");
    private static final int PENNY_MAX_PAGES = 48;

    private final ObjectMapper objectMapper;

    public FlyerCatalogParser() {
        this(new ObjectMapper());
    }

    public FlyerCatalogParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    // --- Discover ---
    public List<DiscoveredPaper> discoverAldiPublications(String html, LocalDate today) {
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        if (html != null) {
            Matcher matcher = ALDI_VIEWER.matcher(html);
            while (matcher.find()) {
                String slug = matcher.group(1);
                String url = "https://szorolap.aldi.hu/" + slug + "/";
                papers.putIfAbsent(slug, aldiPaper(slug, url, today));
            }
        }
        if (papers.isEmpty()) {
            int week = today.get(WeekFields.ISO.weekOfWeekBasedYear());
            int year = today.get(WeekFields.ISO.weekBasedYear());
            String slug = "aldi_online_akcios_ujsag_" + year + "_kw" + String.format("%02d", week);
            papers.putIfAbsent(slug, aldiPaper(
                    slug,
                    "https://szorolap.aldi.hu/" + slug + "/",
                    today));
        }
        return keepCurrentOrUpcoming(papers.values(), today);
    }

    public List<DiscoveredPaper> discoverSparPdfs(String html, LocalDate today) {
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        for (DiscoveredPaper fallback : sparWeeklyFallbacks(today)) {
            papers.putIfAbsent(fallback.sourceKey(), fallback);
        }
        String haystack = html == null ? "" : html.replace("\\/", "/");
        addSparCatalogMatches(papers, SPAR_CATALOG.matcher(haystack));
        addSparCatalogMatches(papers, SPAR_CATALOG_PATH.matcher(haystack));
        addSparMatches(papers, SPAR_PDF.matcher(haystack), today);
        addSparMatches(papers, SPAR_PATH.matcher(haystack), today);
        return keepCurrentOrUpcoming(papers.values(), today);
    }

    public List<DiscoveredPaper> sparWeeklyFallbacks(LocalDate today) {
        List<DiscoveredPaper> papers = new ArrayList<>();
        LocalDate thursday = today.with(DayOfWeek.THURSDAY);
        if (thursday.isAfter(today)) {
            thursday = thursday.minusWeeks(1);
        }
        for (LocalDate start : List.of(thursday, thursday.plusWeeks(1))) {
            papers.add(sparCatalogPaper("spar", start, "1-spar-szorolap", "SPAR szórólap"));
            papers.add(sparCatalogPaper("interspar", start, "2-interspar-szorolap", "INTERSPAR szórólap"));
            papers.add(sparCatalogPaper("spar-market", start, "3-spar-market-city-spar", "SPAR Market"));
        }
        return papers;
    }

    public List<DiscoveredPaper> discoverPennyPapers(String html, LocalDate today) {
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        if (html != null) {
            String haystack = html.replace("\\/", "/").replace("\\u002F", "/");
            Matcher rewe = PENNY_REWE.matcher(haystack);
            while (rewe.find()) {
                DiscoveredPaper paper = pennyRewePaper(rewe.group(1));
                papers.putIfAbsent(paper.sourceKey(), paper);
            }
            Matcher viewers = PENNY_VIEWER.matcher(haystack);
            while (viewers.find() && papers.size() < 8) {
                addPennyViewer(papers, viewers.group(), today);
            }
            Matcher publitas = PUBLITAS.matcher(haystack);
            while (publitas.find() && papers.size() < 8) {
                addPennyViewer(papers, publitas.group(), today);
            }
        }
        for (DiscoveredPaper fallback : pennyWeeklyFallbacks(today)) {
            papers.putIfAbsent(fallback.sourceKey(), fallback);
        }
        return keepCurrentOrUpcoming(papers.values(), today);
    }

    public List<DiscoveredPaper> discoverLidlPapers(String html) {
        List<DiscoveredPaper> papers = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return papers;
        }
        Matcher matcher = LIDL_FLYER.matcher(html);
        while (matcher.find()) {
            String url = matcher.group(1);
            if (url.toLowerCase(Locale.ROOT).contains("regionalis")) {
                continue;
            }
            String id = matcher.group(2).toLowerCase(Locale.ROOT);
            int windowEnd = Math.min(html.length(), matcher.end() + 2500);
            Matcher title = LIDL_TITLE.matcher(html.substring(matcher.end(), windowEnd));
            String name = title.find() ? title.group(1).replaceAll("\\s+", " ").trim() : "";
            if (name.isBlank()) {
                name = "Lidl akciós újság";
            }
            papers.add(new DiscoveredPaper(
                    "lidl",
                    name,
                    url,
                    null,
                    "lidl:" + id,
                    null,
                    null));
        }
        return papers;
    }

    public static String lidlFlyerUrl(String sourceKey) {
        if (sourceKey == null || !sourceKey.startsWith("lidl:")) {
            return null;
        }
        String id = sourceKey.substring("lidl:".length());
        if (!id.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            return null;
        }
        return "https://endpoints.leaflets.schwarz/v4/flyer?flyer_identifier=" + id;
    }

    public ParsedCatalog parseLidlFlyer(DiscoveredPaper paper, String json) {
        if (paper == null) {
            return null;
        }
        try {
            JsonNode flyer = objectMapper.readTree(json == null ? "" : json).path("flyer");
            if (flyer.isMissingNode() || flyer.isNull()) {
                return new ParsedCatalog(paper, List.of(), List.of());
            }
            String title = textOr(flyer.path("title"), paper.title());
            String official = withoutQuery(FlyerUrlPolicy.allowedOrNull(
                    textOr(flyer.path("flyerUrlAbsolute"), paper.officialUrl())));
            if (official == null) {
                official = paper.officialUrl();
            }
            String pdf = FlyerUrlPolicy.allowedOrNull(textOr(flyer.path("pdfUrl"), null));
            LocalDate from = isoDate(flyer.path("offerStartDate"), isoDate(flyer.path("startDate"), paper.validFrom()));
            LocalDate to = isoDate(flyer.path("offerEndDate"), isoDate(flyer.path("endDate"), paper.validTo()));
            DiscoveredPaper resolved = new DiscoveredPaper(
                    "lidl", title, official, pdf, paper.sourceKey(), from, to);
            List<ParsedPage> pages = new ArrayList<>();
            JsonNode pageNodes = flyer.path("pages");
            if (pageNodes.isArray()) {
                for (JsonNode page : pageNodes) {
                    int number = page.path("number").asInt(0);
                    if (number < 1) {
                        continue;
                    }
                    String image = FlyerUrlPolicy.allowedOrNull(textOr(page.path("image"), null));
                    String text = textOr(page.path("keyWords"), "");
                    pages.add(new ParsedPage(number, image, text));
                }
            }
            pages.sort(Comparator.comparingInt(ParsedPage::pageNumber));
            return new ParsedCatalog(resolved, pages, List.of());
        } catch (Exception ex) {
            return new ParsedCatalog(paper, List.of(), List.of());
        }
    }

    public static String rossmannMagazineJsonUrl(String officialUrl) {
        if (officialUrl == null) {
            return null;
        }
        Matcher matcher = ROSSMANN_OFFICIAL.matcher(officialUrl);
        if (!matcher.matches()) {
            return null;
        }
        return "https://magazin.microservices.rossmann.hu/storage/json/"
                + matcher.group(1) + "/" + matcher.group(2) + ".json";
    }

    public static String rossmannMagazinePdfUrl(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        Matcher matcher = ROSSMANN_PDF.matcher(json.replace("\\/", "/"));
        return matcher.find() ? matcher.group(1) : null;
    }

    public List<DiscoveredPaper> discoverRossmannPapers(String json) {
        List<DiscoveredPaper> papers = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return papers;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isArray()) {
                return papers;
            }
            for (JsonNode item : root) {
                int id = item.path("id").asInt(0);
                String slug = textOr(item.path("category_slug"), "").toLowerCase(Locale.ROOT);
                if (id <= 0 || !slug.matches("[a-z0-9-]{1,40}")) {
                    continue;
                }
                String official = "https://shop.rossmann.hu/magazin/" + slug + "/" + id;
                papers.add(new DiscoveredPaper(
                        "rossmann",
                        rossmannTitle(slug),
                        official,
                        null,
                        "rossmann:" + id,
                        null,
                        null));
            }
        } catch (Exception ex) {
            return List.of();
        }
        return papers;
    }

    public ParsedCatalog parseRossmannMagazine(DiscoveredPaper paper, String json) {
        if (paper == null) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(json == null ? "" : json);
            if (!root.isObject()) {
                return new ParsedCatalog(paper, List.of(), List.of());
            }
            LocalDate[] offer = rossmannOfferDates(
                    textOr(root.path("name"), ""),
                    isoDate(root.path("valid_from"), paper.validFrom()),
                    isoDate(root.path("valid_to"), paper.validTo()));
            LocalDate from = offer[0];
            LocalDate to = offer[1];
            DiscoveredPaper resolved = new DiscoveredPaper(
                    "rossmann",
                    paper.title(),
                    paper.officialUrl(),
                    null,
                    paper.sourceKey(),
                    from,
                    to);
            Map<Integer, String> pageText = new LinkedHashMap<>();
            Map<String, ParsedProduct> products = new LinkedHashMap<>();
            JsonNode pois = root.path("pois");
            if (pois.isObject()) {
                pois.fields().forEachRemaining(entry -> collectRossmannProducts(entry.getValue(), products, pageText));
            }
            List<ParsedPage> pages = new ArrayList<>();
            JsonNode pageNodes = root.path("pages");
            if (pageNodes.isObject()) {
                pageNodes.fields().forEachRemaining(entry -> {
                    int number = pageNumber(entry.getKey(), entry.getValue());
                    if (number < 1 || !entry.getValue().isArray()) {
                        return;
                    }
                    String image = rossmannPageImage(entry.getValue());
                    if (image == null) {
                        return;
                    }
                    pages.add(new ParsedPage(number, image, pageText.getOrDefault(number, "")));
                });
            }
            pages.sort(Comparator.comparingInt(ParsedPage::pageNumber));
            List<ParsedProduct> productList = new ArrayList<>(products.values());
            productList.sort(Comparator.comparingInt(ParsedProduct::pageNumber).thenComparing(ParsedProduct::name));
            return new ParsedCatalog(resolved, pages, productList);
        } catch (Exception ex) {
            return new ParsedCatalog(paper, List.of(), List.of());
        }
    }

    private static void collectRossmannProducts(
            JsonNode pois, Map<String, ParsedProduct> products, Map<Integer, String> pageText) {
        if (pois == null || !pois.isArray()) {
            return;
        }
        for (JsonNode poi : pois) {
            int page = poi.path("page").asInt(0);
            String name = rossmannDisplayName(textOr(poi.path("product").path("name"), ""));
            if (page < 1 || name.isBlank()) {
                continue;
            }
            String key = page + ":" + HungarianText.normalize(name);
            if (products.putIfAbsent(key, new ParsedProduct(name, page, null)) == null) {
                pageText.merge(page, name, (left, right) -> left + "\n" + right);
            }
        }
    }

    private static int pageNumber(String key, JsonNode variants) {
        int fromKey = 0;
        try {
            fromKey = Integer.parseInt(key);
        } catch (NumberFormatException ignored) {
        }
        if (fromKey > 0) {
            return fromKey;
        }
        if (variants != null && variants.isArray() && !variants.isEmpty()) {
            return variants.get(0).path("page").asInt(0);
        }
        return 0;
    }

    private static String rossmannPageImage(JsonNode variants) {
        String image = null;
        int bestZoom = -1;
        for (JsonNode variant : variants) {
            int zoom = variant.path("zoom").asInt(-1);
            String path = FlyerUrlPolicy.allowedOrNull(textOr(variant.path("filePath"), null));
            if (path != null && zoom >= bestZoom) {
                bestZoom = zoom;
                image = path;
            }
        }
        return image;
    }

    private static LocalDate[] rossmannOfferDates(String name, LocalDate validFrom, LocalDate validTo) {
        LocalDate[] fallback = new LocalDate[] {validFrom, validTo};
        if (name == null || name.isBlank()) {
            return fallback;
        }
        Matcher matcher = ROSSMANN_NAME_DATES.matcher(name);
        if (!matcher.find()) {
            return fallback;
        }
        int year = validFrom != null ? validFrom.getYear() : LocalDate.now().getYear();
        try {
            LocalDate from = LocalDate.of(year, Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
            int endMonth = Integer.parseInt(matcher.group(3));
            int endYear = endMonth < from.getMonthValue() ? year + 1 : year;
            LocalDate to = LocalDate.of(endYear, endMonth, Integer.parseInt(matcher.group(4)));
            if (validFrom != null && Math.abs(validFrom.toEpochDay() - from.toEpochDay()) > 40) {
                return fallback;
            }
            return new LocalDate[] {from, to};
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    static String rossmannDisplayName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String name = raw.replaceAll("\\s+", " ").trim();
        name = name.replaceAll("(?iu)\\s*(?:[-–]\\s*)?\\d+\\s*db\\s*$", "");
        name = name.replaceAll("(?iu)\\s+by\\s+\\p{L}[\\p{L}0-9]*", "");
        name = name.replaceAll("(?iu)\\s+\\p{L}+\\s+ízű(?=\\s|$)", "");
        return name.replaceAll("\\s+", " ").replaceAll("^[\\s\\-–]+|[\\s\\-–]+$", "").trim();
    }

    private static String rossmannTitle(String slug) {
        return switch (slug) {
            case "baba" -> "Rossmann baba";
            case "joker" -> "Rossmann Joker";
            case "nyitasi-akciok" -> "Rossmann nyitási akciók";
            case "egyeb" -> "Rossmann ajánlat";
            default -> "Rossmann magazin";
        };
    }

    public List<DiscoveredPaper> discoverDmPapers(String body) {
        List<DiscoveredPaper> papers = new ArrayList<>();
        if (body == null || body.isBlank()) {
            return papers;
        }
        List<String> slugs = new ArrayList<>();
        Matcher matcher = DM_PUBLICATION.matcher(body);
        while (matcher.find()) {
            String slug = matcher.group(1).toLowerCase(Locale.ROOT);
            if ("page".equals(slug) || slugs.contains(slug)) {
                continue;
            }
            slugs.add(slug);
        }
        for (String slug : slugs) {
            LocalDate slugDate = dmSlugDate(slug);
            int year = slugDate == null ? 0 : slugDate.getYear();
            LocalDate[] printed = dmPrintedRange(body, year);
            LocalDate from = slugDate;
            LocalDate to = null;
            if (printed[0] != null && (slugs.size() == 1 || from == null || printed[0].equals(from))) {
                from = printed[0];
                to = printed[1];
            }
            papers.add(new DiscoveredPaper(
                    "dm",
                    dmTitle(slug),
                    "https://magazin.dm.hu/" + slug + "/",
                    null,
                    "dm:" + slug,
                    from,
                    to));
        }
        return papers;
    }

    public List<DiscoveredPaper> discoverMetroPapers(String json, LocalDate today) {
        List<DiscoveredPaper> papers = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return papers;
        }
        try {
            JsonNode items = objectMapper.readTree(json).path("items");
            if (!items.isArray()) {
                return papers;
            }
            for (JsonNode item : items) {
                String slug = textOr(item.path("slug"), "").toLowerCase(Locale.ROOT);
                if (!METRO_SLUG.matcher(slug).matches()) {
                    continue;
                }
                String title = textOr(item.path("name"), "").replaceAll("\\s+", " ").trim();
                if (title.isBlank()) {
                    title = "METRO katalógus";
                }
                papers.add(new DiscoveredPaper(
                        "metro",
                        title,
                        "https://katalogus.metro.hu/" + slug + "/",
                        null,
                        "metro:" + slug,
                        isoDate(item.path("validFrom"), null),
                        isoDate(item.path("validTo"), null)));
            }
        } catch (Exception ignored) {
            return List.of();
        }
        List<DiscoveredPaper> current = keepCurrentOrUpcoming(papers, today);
        current.sort(Comparator
                .comparing((DiscoveredPaper paper) -> paper.validTo() == null)
                .thenComparing(paper -> paper.validFrom() == null)
                .thenComparing(DiscoveredPaper::validFrom, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(DiscoveredPaper::title, String.CASE_INSENSITIVE_ORDER));
        return current;
    }

    public List<DiscoveredPaper> discoverRealPapers(String html, LocalDate today) {
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        if (html == null || html.isBlank()) {
            return List.of();
        }
        Matcher links = REAL_PDF_LINK.matcher(html);
        while (links.find()) {
            String pdf = absoluteRealPdf(links.group(1));
            if (pdf == null) {
                continue;
            }
            String title = nearestRealTitle(html, links.start());
            LocalDate[] range = realRange(pdf);
            DiscoveredPaper paper = new DiscoveredPaper(
                    "real", title, pdf, pdf, realSourceKey(pdf), range[0], range[1]);
            DiscoveredPaper previous = papers.get(pdf);
            if (previous == null) {
                papers.put(pdf, paper);
            } else {
                papers.put(pdf, new DiscoveredPaper(
                        "real",
                        joinRealTitles(previous.title(), title),
                        previous.officialUrl(),
                        previous.pdfUrl(),
                        previous.sourceKey(),
                        previous.validFrom(),
                        previous.validTo()));
            }
        }
        return keepCurrentOrUpcoming(papers.values(), today);
    }

    static LocalDate[] realRange(String pdfUrl) {
        LocalDate[] range = new LocalDate[2];
        if (pdfUrl == null) {
            return range;
        }
        Matcher upload = REAL_UPLOAD_DATE.matcher(pdfUrl);
        if (!upload.find()) {
            return range;
        }
        int year = Integer.parseInt(upload.group(1));
        int uploadMonth = Integer.parseInt(upload.group(2));
        Matcher file = REAL_FILE_RANGE.matcher(pdfUrl);
        if (file.find()) {
            int month = realMonth(file.group(1));
            if (month == 0) {
                return range;
            }
            try {
                int startDay = Integer.parseInt(file.group(2));
                int endDay = Integer.parseInt(file.group(3));
                LocalDate from = LocalDate.of(year, month, startDay);
                int endMonth = month;
                int endYear = year;
                if (endDay < startDay) {
                    endMonth++;
                    if (endMonth == 13) {
                        endMonth = 1;
                        endYear++;
                    }
                }
                LocalDate to = LocalDate.of(endYear, endMonth, endDay);
                if (!to.isBefore(from)) {
                    range[0] = from;
                    range[1] = to;
                }
            } catch (RuntimeException ignored) {
                return new LocalDate[2];
            }
            return range;
        }
        int month = 0;
        Matcher named = REAL_MONTH_NAME.matcher(pdfUrl);
        if (named.find()) {
            month = realMonth(named.group(1));
        }
        if (month == 0) {
            Matcher numeric = REAL_NUMERIC_MONTH.matcher(pdfUrl);
            if (numeric.find() && numeric.group(2).equals(Integer.toString(year))) {
                month = Integer.parseInt(numeric.group(1));
            }
        }
        if (month == 0) {
            month = uploadMonth;
        }
        if (month < 1 || month > 12) {
            return range;
        }
        LocalDate from = LocalDate.of(year, month, 1);
        range[0] = from;
        range[1] = from.withDayOfMonth(from.lengthOfMonth());
        return range;
    }

    private static String absoluteRealPdf(String href) {
        if (href == null || href.isBlank()) {
            return null;
        }
        String trimmed = href.trim().replace("&amp;", "&");
        if (trimmed.startsWith("//")) {
            trimmed = "https:" + trimmed;
        } else if (trimmed.startsWith("/")) {
            trimmed = "https://real.hu" + trimmed;
        }
        try {
            java.net.URI uri = java.net.URI.create(trimmed);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !(host.equals("real.hu") || host.equals("www.real.hu"))
                    || !path.toLowerCase(Locale.ROOT).contains("/wp-content/uploads/")
                    || !path.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                return null;
            }
            String pdf = "https://real.hu" + path;
            return FlyerUrlPolicy.isAllowed(pdf) ? pdf : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String nearestRealTitle(String html, int linkAt) {
        int from = Math.max(0, linkAt - 8000);
        Matcher matcher = REAL_H3.matcher(html.substring(from, linkAt));
        String title = "";
        while (matcher.find()) {
            title = matcher.group(1).replaceAll("\\s+", " ").trim();
        }
        return title.isBlank() ? "Reál ajánlat" : title;
    }

    private static String joinRealTitles(String left, String right) {
        if (left == null || left.isBlank()) {
            return right;
        }
        if (right == null || right.isBlank() || left.equals(right) || left.contains(right)) {
            return left;
        }
        int dash = left.lastIndexOf(" - ");
        if (dash > 0 && right.startsWith(left.substring(0, dash + 3))) {
            return left + ", " + right.substring(dash + 3);
        }
        return left + ", " + right;
    }

    private static String realSourceKey(String pdfUrl) {
        String file = pdfUrl.substring(pdfUrl.lastIndexOf('/') + 1);
        String slug = HungarianText.normalize(file).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (slug.endsWith("-pdf")) {
            slug = slug.substring(0, slug.length() - 4);
        }
        return "real:" + slug;
    }

    private static int realMonth(String name) {
        return switch (HungarianText.normalize(name)) {
            case "januar" -> 1;
            case "februar" -> 2;
            case "marcius" -> 3;
            case "aprilis" -> 4;
            case "majus" -> 5;
            case "junius" -> 6;
            case "julius" -> 7;
            case "augusztus" -> 8;
            case "szeptember" -> 9;
            case "oktober" -> 10;
            case "november" -> 11;
            case "december" -> 12;
            default -> 0;
        };
    }

    public ParsedCatalog parseCbaFeatured(String html, LocalDate today) {
        if (html == null || html.isBlank()) {
            return null;
        }
        LocalDate[] range = cbaValidity(html);
        if (range[0] == null || !isCurrentOrUpcoming(range[0], range[1], today)) {
            return null;
        }
        List<ParsedPage> pages = new ArrayList<>();
        List<ParsedProduct> products = new ArrayList<>();
        Matcher matcher = CBA_PRODUCT.matcher(html);
        while (matcher.find() && pages.size() < 24) {
            String image = cbaHttps(matcher.group(1));
            String name = matcher.group(2).replaceAll("\\s+", " ").trim();
            if (image == null || name.length() < 3 || isWeakProductName(name)) {
                continue;
            }
            int page = pages.size() + 1;
            pages.add(new ParsedPage(page, image, name));
            products.add(new ParsedProduct(name, page, image));
        }
        if (pages.isEmpty()) {
            return null;
        }
        return new ParsedCatalog(
                new DiscoveredPaper(
                        "cba",
                        "CBA kiemelt termékek",
                        "https://www.cba.hu/",
                        null,
                        "cba:kiemelt:" + range[0],
                        range[0],
                        range[1]),
                pages,
                products);
    }

    public List<DiscoveredPaper> discoverCbaPosters(String html, LocalDate today) {
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        Map<String, YearMonth> months = new LinkedHashMap<>();
        if (html == null || html.isBlank()) {
            return List.of();
        }
        Matcher matcher = CBA_IMAGE.matcher(html);
        while (matcher.find()) {
            String file = matcher.group(3);
            if (CBA_THUMB.matcher(file).find()) {
                continue;
            }
            String image = "https://www.cba.hu/wp-content/uploads/"
                    + matcher.group(1) + "/" + matcher.group(2) + "/" + file;
            if (!FlyerUrlPolicy.isAllowed(image) || papers.containsKey(image)) {
                continue;
            }
            int year = Integer.parseInt(matcher.group(1));
            int month = realMonth(file);
            if (month == 0) {
                month = Integer.parseInt(matcher.group(2));
            }
            LocalDate from = null;
            LocalDate to = null;
            if (month >= 1 && month <= 12) {
                from = LocalDate.of(year, month, 1);
                to = from.plusMonths(1).minusDays(1);
                months.put(image, YearMonth.of(year, month));
            }
            papers.put(image, new DiscoveredPaper(
                    "cba",
                    cbaPosterTitle(file),
                    "https://www.cba.hu/aktualis-ajanlataink/",
                    image,
                    "cba:" + cbaSlug(file),
                    from,
                    to));
        }
        YearMonth newest = months.values().stream().max(Comparator.naturalOrder()).orElse(null);
        if (newest == null || today != null && newest.isBefore(YearMonth.from(today).minusMonths(1))) {
            return List.of();
        }
        List<DiscoveredPaper> kept = new ArrayList<>();
        for (Map.Entry<String, DiscoveredPaper> entry : papers.entrySet()) {
            if (!newest.equals(months.get(entry.getKey()))) {
                continue;
            }
            DiscoveredPaper paper = entry.getValue();
            if (today != null && paper.validTo() != null && paper.validTo().isBefore(today)) {
                paper = new DiscoveredPaper(
                        paper.store(),
                        paper.title(),
                        paper.officialUrl(),
                        paper.pdfUrl(),
                        paper.sourceKey(),
                        paper.validFrom(),
                        today.withDayOfMonth(today.lengthOfMonth()));
            }
            kept.add(paper);
        }
        return kept;
    }

    static LocalDate[] cbaValidity(String text) {
        LocalDate[] range = new LocalDate[2];
        if (text == null) {
            return range;
        }
        Matcher matcher = CBA_VALID.matcher(text);
        if (!matcher.find()) {
            return range;
        }
        try {
            int startYear = Integer.parseInt(matcher.group(1));
            LocalDate from = LocalDate.of(
                    startYear, Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
            int endYear = matcher.group(4) != null ? Integer.parseInt(matcher.group(4)) : startYear;
            int endMonth = Integer.parseInt(matcher.group(5));
            if (matcher.group(4) == null && endMonth < from.getMonthValue()) {
                endYear++;
            }
            LocalDate to = LocalDate.of(endYear, endMonth, Integer.parseInt(matcher.group(6)));
            if (!to.isBefore(from)) {
                range[0] = from;
                range[1] = to;
            }
        } catch (RuntimeException ignored) {
            return new LocalDate[2];
        }
        return range;
    }

    private static String cbaPosterTitle(String file) {
        String name = file.replaceAll("(?i)\\.(?:jpe?g|png|webp)$", "")
                .replace('_', ' ')
                .replace('-', ' ');
        name = name.replaceAll("(?i)\\bop\\b", " ");
        name = name.replaceAll("(?i)\\boktober(?:\\s+[ivx]+)?\\b", " ");
        name = name.replaceAll("(?i)\\bcba\\s+prima\\b", "CBA Príma");
        name = name.replaceAll("\\s+", " ").trim();
        return name.isBlank() ? "CBA ajánlat" : name;
    }

    private static String cbaSlug(String file) {
        String slug = HungarianText.normalize(file).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return slug.replaceAll("-(?:jpe?g|png|webp)$", "");
    }

    private static String cbaHttps(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String trimmed = url.trim().replace("&amp;", "&");
        return FlyerUrlPolicy.isAllowed(trimmed) ? trimmed : null;
    }

    public List<DiscoveredPaper> discoverMediaMarktPapers(String html, LocalDate today) {
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        if (html == null || html.isBlank()) {
            return List.of();
        }
        Matcher matcher = MM_TEASER.matcher(html);
        while (matcher.find()) {
            String path = matcher.group(2);
            String slug = path.substring(path.lastIndexOf('/') + 1);
            if (papers.containsKey(slug)) {
                continue;
            }
            LocalDate[] range = mediaMarktRange(matcher.group(1));
            if (range[0] == null) {
                continue;
            }
            String image = mediaMarktImage(html, matcher.end(), slug);
            papers.put(slug, new DiscoveredPaper(
                    "mediamarkt",
                    matcher.group(3).replaceAll("\\s+", " ").trim(),
                    "https://www.mediamarkt.hu" + path,
                    image,
                    "mediamarkt:" + slug + ":" + range[0],
                    range[0],
                    range[1]));
        }
        return keepCurrentOrUpcoming(papers.values(), today);
    }

    public List<ParsedProduct> mediaMarktProducts(String html, int pageNumber) {
        LinkedHashMap<String, ParsedProduct> products = new LinkedHashMap<>();
        if (html == null || html.isBlank()) {
            return List.of();
        }
        Map<String, String> images = mediaMarktImages(html);
        Matcher matcher = MM_PRODUCT.matcher(html);
        List<ParsedProduct> found = new ArrayList<>();
        while (matcher.find() && found.size() < 40) {
            String name = mediaMarktUnescape(matcher.group(1)).replaceAll("\\s+", " ").trim();
            if (name.length() < 4 || isWeakProductName(name) || "termék neve".equalsIgnoreCase(name)) {
                continue;
            }
            found.add(new ParsedProduct(name, pageNumber, images.get(nearestMediaId(html, matcher.start()))));
        }
        boolean photos = found.stream().anyMatch(product -> product.imageUrl() != null);
        int photoPage = 1;
        for (ParsedProduct product : found) {
            if (photos && product.imageUrl() == null) {
                continue;
            }
            int page = product.imageUrl() == null ? pageNumber : photoPage++;
            products.putIfAbsent(
                    page + ":" + HungarianText.normalize(product.name()),
                    new ParsedProduct(product.name(), page, product.imageUrl()));
        }
        return new ArrayList<>(products.values());
    }

    private static Map<String, String> mediaMarktImages(String html) {
        Map<String, String> images = new LinkedHashMap<>();
        Matcher matcher = MM_PRODUCT_IMAGE.matcher(html);
        while (matcher.find()) {
            String image = mediaMarktUnescape(matcher.group(2));
            int query = image.indexOf('?');
            if (query >= 0) {
                image = image.substring(0, query);
            }
            if (FlyerUrlPolicy.isAllowed(image)) {
                images.putIfAbsent(matcher.group(1), image);
            }
        }
        return images;
    }

    private static String nearestMediaId(String html, int end) {
        int start = Math.max(0, end - 2500);
        Matcher matcher = MM_MEDIA_ID.matcher(html.substring(start, end));
        String id = null;
        while (matcher.find()) {
            id = matcher.group(1);
        }
        return id;
    }

    static LocalDate[] mediaMarktRange(String text) {
        LocalDate[] range = new LocalDate[2];
        if (text == null) {
            return range;
        }
        Matcher matcher = MM_RANGE.matcher(text);
        if (!matcher.find()) {
            return range;
        }
        try {
            int startYear = Integer.parseInt(matcher.group(1));
            LocalDate from = LocalDate.of(
                    startYear, Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
            int endYear = matcher.group(4) != null ? Integer.parseInt(matcher.group(4)) : startYear;
            int endMonth = Integer.parseInt(matcher.group(5));
            if (matcher.group(4) == null && endMonth < from.getMonthValue()) {
                endYear++;
            }
            LocalDate to = LocalDate.of(endYear, endMonth, Integer.parseInt(matcher.group(6)));
            if (!to.isBefore(from)) {
                range[0] = from;
                range[1] = to;
            }
        } catch (RuntimeException ignored) {
            return new LocalDate[2];
        }
        return range;
    }

    private static String mediaMarktImage(String html, int from, String slug) {
        int nextDate = html.indexOf("Érvényes:", from);
        int end = nextDate < 0 ? html.length() : nextDate;
        end = Math.min(end, from + 12000);
        if (from >= end) {
            return null;
        }
        Matcher matcher = MM_IMAGE.matcher(html.substring(from, end));
        String fallback = null;
        while (matcher.find()) {
            String image = matcher.group().replace("&amp;", "&");
            int query = image.indexOf('?');
            if (query >= 0) {
                image = image.substring(0, query);
            }
            if (!FlyerUrlPolicy.isAllowed(image)) {
                continue;
            }
            if (image.toLowerCase(Locale.ROOT).contains(slug)) {
                return image;
            }
            if (fallback == null) {
                fallback = image;
            }
        }
        return fallback;
    }

    private static String mediaMarktUnescape(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        Matcher matcher = MM_UNICODE.matcher(value);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            int code = Integer.parseInt(matcher.group(1), 16);
            matcher.appendReplacement(out, Matcher.quoteReplacement(String.valueOf((char) code)));
        }
        matcher.appendTail(out);
        return out.toString().replace("\\/", "/").replace("\\\"", "\"");
    }

    public List<ParsedProduct> dmProducts(String hotspotsJson, int pageNumber, String pageText) {
        LinkedHashMap<String, ParsedProduct> products = new LinkedHashMap<>();
        if (hotspotsJson == null || hotspotsJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(hotspotsJson);
            if (!root.isArray()) {
                return List.of();
            }
            for (JsonNode hotspot : root) {
                JsonNode list = hotspot.path("products");
                if (!list.isArray()) {
                    continue;
                }
                for (JsonNode product : list) {
                    String name = dmDisplayName(
                            textOr(product.path("title"), ""),
                            pageText,
                            textOr(product.path("brand"), ""));
                    if (name.length() < 4 || isWeakProductName(name)) {
                        continue;
                    }
                    products.putIfAbsent(
                            pageNumber + ":" + HungarianText.normalize(name),
                            new ParsedProduct(name, pageNumber, null));
                    if (products.size() >= 80) {
                        return new ArrayList<>(products.values());
                    }
                }
            }
        } catch (Exception ignored) {
            return List.of();
        }
        return new ArrayList<>(products.values());
    }

    public List<ParsedProduct> metroProducts(String pageText, int pageNumber) {
        if (pageText == null || pageText.isBlank()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        for (String raw : pageText.split("\\R")) {
            lines.add(raw.replace('\u00a0', ' ').replaceAll("\\s+", " ").trim());
        }
        LinkedHashMap<String, ParsedProduct> products = new LinkedHashMap<>();
        List<String> group = new ArrayList<>();
        for (int i = 0; i < lines.size() && products.size() < 80; i++) {
            String line = lines.get(i);
            if (line.isEmpty() || metroSkipLine(line) || metroSlogan(line)) {
                addMetroGroup(products, group, pageNumber);
                continue;
            }
            String readable = line.replaceFirst("^\\d{3,6},(?=\\p{L})", "");
            if (readable.isBlank() || metroSkipLine(readable) || metroSlogan(readable)) {
                addMetroGroup(products, group, pageNumber);
                continue;
            }
            String following = i + 1 < lines.size() ? lines.get(i + 1) : "";
            String next = following.isBlank() || metroSkipLine(following) || metroSlogan(following)
                    ? ""
                    : following;
            if (metroStartsProduct(readable, next, group)) {
                addMetroGroup(products, group, pageNumber);
            }
            group.add(readable);
        }
        addMetroGroup(products, group, pageNumber);
        return new ArrayList<>(products.values());
    }

    private static boolean metroStartsProduct(String line, String next, List<String> group) {
        if (group.isEmpty() || !metroTitleLine(line)) {
            return false;
        }
        boolean described = group.stream().anyMatch(part -> !metroTitleLine(part));
        if (!described) {
            return metroBrandLine(line) && !next.isBlank() && metroNamedStack(group);
        }
        return !next.isBlank() || metroBrandLine(line);
    }

    private static boolean metroNamedStack(List<String> group) {
        for (String part : group) {
            if (part.indexOf(' ') >= 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean metroTitleLine(String line) {
        String[] words = line.split(" ");
        if (words.length < 1 || words.length > 2) {
            return false;
        }
        for (String word : words) {
            if (word.length() < 2 || !Character.isUpperCase(word.charAt(0)) || word.chars().anyMatch(Character::isDigit)) {
                return false;
            }
        }
        return true;
    }

    private static void addMetroGroup(
            Map<String, ParsedProduct> products, List<String> group, int pageNumber) {
        if (group.isEmpty() || products.size() >= 80) {
            group.clear();
            return;
        }
        String name = tidyProductName(String.join(" ", group));
        group.clear();
        if (name.isBlank() || isJunkProductName(name) || metroPackLine(name)) {
            return;
        }
        products.putIfAbsent(
                pageNumber + ":" + HungarianText.normalize(name),
                new ParsedProduct(name, pageNumber, null));
    }

    private static boolean metroBrandLine(String line) {
        if (line.indexOf(' ') >= 0 || line.length() < 3 || line.length() > 18) {
            return false;
        }
        if (line.chars().anyMatch(Character::isDigit)) {
            return false;
        }
        return line.equals(line.toUpperCase(Locale.forLanguageTag("hu")));
    }

    private static boolean metroSkipLine(String line) {
        if (line.length() < 3) {
            return true;
        }
        String folded = HungarianText.normalize(line);
        if (folded.equals("metro")
                || folded.contains("metro.hu")
                || folded.contains("eseten")
                || folded.matches("tobbfele|ketfele|gyujto|csomag|darab|doboz|lap")
                || folded.contains("hogy")
                || folded.contains("kedvenc")
                || folded.contains("kedvezmeny")
                || folded.matches(".*(januar|februar|marcius|aprilis|majus|junius|julius|augusztus|szeptember|oktober|november|december).*")) {
            return true;
        }
        if (line.split("\\s+").length >= 5 || metroPackLine(line)) {
            return true;
        }
        return line.matches("(?iu).*\\d[\\d\\s.]*,-.*")
                || line.matches("(?iu)^[\\d\\s./,+%\\-–]+$")
                || line.matches("(?iu)^(?:kb\\.\\s*)?\\d.*(?:g|kg|dkg|ml|l|db)(?:/|\\b).*")
                || line.matches("(?iu)^20\\d{2}\\.?$");
    }

    private static boolean metroSlogan(String line) {
        String folded = HungarianText.normalize(line);
        return folded.contains("erdemel")
                || folded.contains("finom etel")
                || folded.contains("dobd fel")
                || folded.contains("kulonleges")
                || folded.equals("valami")
                || folded.contains("hozd ki")
                || folded.contains("legtobbet")
                || folded.contains("vasarlasaid")
                || folded.contains("ajanlatainkat")
                || folded.equals("tovabbi")
                || folded.startsWith("keresd");
    }

    private static boolean metroPackLine(String line) {
        String folded = HungarianText.normalize(line);
        return folded.matches("\\d+\\s*(?:db|gyujto|kg|csomag|darab|doboz)\\s*[:.]?\\s*(?:\\d.*)?");
    }

    static String dmTitle(String slug) {
        String head = slug == null ? "" : slug.replaceFirst("(?i)_?20\\d{2}-\\d{2}-\\d{2}$", "")
                .replace('_', ' ')
                .trim();
        if (head.isBlank()) {
            return "dm magazin";
        }
        return "dm " + head;
    }

    static LocalDate[] dmPrintedRange(String text, int yearHint) {
        LocalDate[] range = new LocalDate[2];
        if (text == null || text.isBlank()) {
            return range;
        }
        Matcher matcher = DM_PRINTED_RANGE.matcher(text);
        if (!matcher.find()) {
            return range;
        }
        int year = matcher.group(1) != null ? Integer.parseInt(matcher.group(1)) : yearHint;
        int startMonth = dmMonth(matcher.group(2));
        int endMonth = matcher.group(4) != null ? dmMonth(matcher.group(4)) : startMonth;
        if (year < 2000 || startMonth == 0 || endMonth == 0) {
            return range;
        }
        try {
            LocalDate from = LocalDate.of(year, startMonth, Integer.parseInt(matcher.group(3)));
            LocalDate to = LocalDate.of(endMonth < startMonth ? year + 1 : year, endMonth, Integer.parseInt(matcher.group(5)));
            if (!to.isBefore(from)) {
                range[0] = from;
                range[1] = to;
            }
        } catch (RuntimeException ignored) {
            return new LocalDate[2];
        }
        return range;
    }

    static String dmDisplayName(String rawTitle, String pageText) {
        return dmDisplayName(rawTitle, pageText, "");
    }

    static String dmDisplayName(String rawTitle, String pageText, String catalogBrand) {
        if (rawTitle == null || rawTitle.isBlank()) {
            return "";
        }
        String title = rawTitle.replaceAll("\\s+", " ").trim();
        if (title.indexOf('{') >= 0 || title.toLowerCase(Locale.ROOT).contains("http")) {
            return "";
        }
        String brand = dmPrintedBrand(title, pageText);
        if (brand.isBlank() && !dmTitleAlreadyShowsNearbyLine(title, pageText)) {
            brand = catalogBrand == null ? "" : catalogBrand.replaceAll("\\s+", " ").trim();
        }
        if (brand.isBlank() || HungarianText.normalize(title).contains(HungarianText.normalize(brand))) {
            return title;
        }
        return (brand + " " + title).replaceAll("\\s+", " ").trim();
    }

    private static LocalDate dmSlugDate(String slug) {
        Matcher matcher = DM_SLUG_DATE.matcher(slug == null ? "" : slug);
        if (!matcher.find()) {
            return null;
        }
        try {
            return LocalDate.parse(matcher.group(1));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static int dmMonth(String name) {
        return switch (HungarianText.normalize(name)) {
            case "januar" -> 1;
            case "februar" -> 2;
            case "marcius" -> 3;
            case "aprilis" -> 4;
            case "majus" -> 5;
            case "junius" -> 6;
            case "julius" -> 7;
            case "augusztus" -> 8;
            case "szeptember" -> 9;
            case "oktober" -> 10;
            case "november" -> 11;
            case "december" -> 12;
            default -> 0;
        };
    }

    private static String dmPrintedBrand(String title, String pageText) {
        int match = dmBestTitleLine(title, pageText);
        if (match < 0) {
            return "";
        }
        String normTitle = HungarianText.normalize(title);
        String[] lines = pageText.split("\\R");
        for (int i = match - 1; i >= 0; i--) {
            String line = lines[i].replaceAll("\\s+", " ").trim();
            if (line.isBlank() || dmSkipLine(line) || dmLineBelongsToTitle(line, normTitle)) {
                continue;
            }
            return dmLooksLikeBrand(line) ? line : "";
        }
        return "";
    }

    private static boolean dmTitleAlreadyShowsNearbyLine(String title, String pageText) {
        int match = dmBestTitleLine(title, pageText);
        if (match < 0 || pageText == null) {
            return false;
        }
        String normTitle = HungarianText.normalize(title);
        String[] lines = pageText.split("\\R");
        int seen = 0;
        for (int i = match - 1; i >= 0 && seen < 4; i--) {
            String line = lines[i].replaceAll("\\s+", " ").trim();
            if (line.isBlank() || dmSkipLine(line)) {
                continue;
            }
            seen++;
            String norm = HungarianText.normalize(line);
            if (norm.length() >= 4 && !dmGenericWord(norm) && normTitle.contains(norm)) {
                return true;
            }
        }
        return false;
    }

    private static int dmBestTitleLine(String title, String pageText) {
        if (pageText == null || pageText.isBlank() || title == null || title.isBlank()) {
            return -1;
        }
        String normTitle = HungarianText.normalize(title);
        String[] lines = pageText.split("\\R");
        int match = -1;
        int bestScore = 0;
        for (int i = 0; i < lines.length; i++) {
            int score = dmTitleScore(lines[i], normTitle);
            if (score > bestScore) {
                bestScore = score;
                match = i;
            }
        }
        return match;
    }

    private static int dmTitleScore(String line, String normTitle) {
        String norm = HungarianText.normalize(line);
        int score = 0;
        boolean distinctive = false;
        for (String word : norm.split(" ")) {
            if (word.length() < 4 || dmGenericWord(word)) {
                continue;
            }
            distinctive = true;
            if (!dmContainsWord(normTitle, word)) {
                return 0;
            }
            score++;
        }
        return distinctive ? score : 0;
    }

    private static boolean dmGenericWord(String word) {
        return word.equals("ajandekcsomag")
                || word.equals("ajandek")
                || word.equals("csomag")
                || word.equals("termek")
                || word.equals("termekek")
                || word.equals("termekre")
                || word.equals("tobbfele");
    }

    private static boolean dmLineBelongsToTitle(String line, String normTitle) {
        String norm = HungarianText.normalize(line);
        boolean any = false;
        for (String word : norm.split(" ")) {
            if (word.length() < 4) {
                continue;
            }
            any = true;
            if (!dmContainsWord(normTitle, word)) {
                return false;
            }
        }
        return any;
    }

    private static boolean dmContainsWord(String normTitle, String word) {
        int from = 0;
        while (from <= normTitle.length() - word.length()) {
            int index = normTitle.indexOf(word, from);
            if (index < 0) {
                return false;
            }
            boolean left = index == 0 || !Character.isLetterOrDigit(normTitle.charAt(index - 1));
            int end = index + word.length();
            boolean right = end >= normTitle.length() || !Character.isLetterOrDigit(normTitle.charAt(end));
            if (left && right) {
                return true;
            }
            from = index + 1;
        }
        return false;
    }

    private static boolean dmSkipLine(String line) {
        String norm = HungarianText.normalize(line);
        if (norm.isBlank() || norm.equals("ft") || norm.startsWith("ft ")) {
            return true;
        }
        if (norm.matches("[\\d\\s.,]+")) {
            return true;
        }
        if (norm.matches(".*\\d+\\s*(ml|g|kg|dkg|liter|db).*")) {
            return true;
        }
        return norm.matches(".*(januar|februar|marcius|aprilis|majus|junius|julius|augusztus|szeptember|oktober|november|december).*")
                && norm.matches(".*20\\d{2}.*");
    }

    private static boolean dmLooksLikeBrand(String line) {
        String trimmed = line.replaceAll("\\s+", " ").trim();
        if (trimmed.length() < 2 || trimmed.length() > 32 || trimmed.chars().anyMatch(Character::isDigit)) {
            return false;
        }
        String[] words = trimmed.split(" ");
        if (words.length > 3) {
            return false;
        }
        if (words.length == 1 && words[0].matches("(?U)dm\\p{Lu}\\p{L}*")) {
            return true;
        }
        for (String word : words) {
            if (word.isEmpty() || !Character.isUpperCase(word.charAt(0))) {
                return false;
            }
        }
        return true;
    }

    public List<DiscoveredPaper> discoverAuchanPapers(String html, LocalDate today) {
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        String haystack = unescapeEmbeddedUrls(html);
        Matcher matcher = AUCHAN_CATALOG.matcher(haystack);
        while (matcher.find()) {
            String relPath = matcher.group(1).replaceAll("/+$", "");
            String slug = matcher.group(2).replaceAll("/+$", "");
            LocalDate[] dates = parseAuchanDates(slug);
            if (dates[0] == null || dates[1] == null) {
                continue;
            }
            String officialUrl = "https://reklamujsag.auchan.hu/online-katalogusok/" + relPath + "/";
            String sourceKey = "auchan:" + slug;
            papers.putIfAbsent(sourceKey, new DiscoveredPaper(
                    "auchan",
                    formatAuchanTitle(slug),
                    officialUrl,
                    null,
                    sourceKey,
                    dates[0],
                    dates[1]
            ));
        }
        for (DiscoveredPaper fallback : auchanWeeklyFallbacks(today)) {
            papers.putIfAbsent(fallback.sourceKey(), fallback);
        }
        return keepCurrentOrUpcoming(papers.values(), today);
    }

    public List<DiscoveredPaper> auchanWeeklyFallbacks(LocalDate today) {
        List<DiscoveredPaper> papers = new ArrayList<>();
        LocalDate thursday = today.with(DayOfWeek.THURSDAY);
        if (thursday.isAfter(today)) {
            thursday = thursday.minusWeeks(1);
        }
        for (LocalDate start : List.of(thursday, thursday.plusWeeks(1))) {
            int year = start.getYear();
            int week = start.get(WeekFields.ISO.weekOfWeekBasedYear());
            LocalDate end = start.plusDays(6);
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MM-dd");
            String startStr = start.format(fmt);
            String endStr = end.format(fmt);
            String hiperSlug = String.format("%04d-%s-%s-heti-hipermarket-ajanlataink", year, startStr, endStr);
            String hiperUrl = "https://reklamujsag.auchan.hu/online-katalogusok/"
                    + year + "/tr" + String.format("%02d", week) + "/" + hiperSlug + "/";
            papers.add(new DiscoveredPaper(
                    "auchan", "Auchan Hipermarket", hiperUrl, null, "auchan:" + hiperSlug, start, end));
            String szuperSlug = String.format("%04d-%s-%s-heti-szupermarket-ajanlataink", year, startStr, endStr);
            String szuperUrl = "https://reklamujsag.auchan.hu/online-katalogusok/"
                    + year + "/tr" + String.format("%02d", week) + "/" + szuperSlug + "/";
            papers.add(new DiscoveredPaper(
                    "auchan", "Auchan Szupermarket", szuperUrl, null, "auchan:" + szuperSlug, start, end));
        }
        return papers;
    }

    // --- Parse ---
    public List<ParsedCatalog> parseCoopFlyers(String html, LocalDate today) {
        List<ParsedCatalog> catalogs = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return catalogs;
        }
        Map<String, ParsedCatalog> byKey = new LinkedHashMap<>();
        for (String slide : html.split("swiper-slide")) {
            Matcher image = COOP_SLIDE_IMAGE.matcher(slide);
            Matcher title = COOP_TITLE.matcher(slide);
            if (!image.find() || !title.find()) {
                continue;
            }
            String imageUrl = image.group(1);
            Matcher file = COOP_LEAFLET_FILE.matcher(imageUrl);
            if (!file.find()) {
                continue;
            }
            LocalDate[] range = hungarianDateRange(slide);
            if (range[0] == null || range[1] == null) {
                continue;
            }
            String stamp = range[0].format(DateTimeFormatter.BASIC_ISO_DATE);
            if (!imageUrl.contains(stamp)) {
                continue;
            }
            if (!isCurrentOrUpcoming(range[0], range[1], today)) {
                continue;
            }
            String cleanTitle = title.group(1).replaceAll("\\s+", " ").trim();
            String slug = coopCatalogSlug(file.group(1), cleanTitle, range[0].getYear());
            if (slug == null) {
                continue;
            }
            String sourceKey = "coop:" + slug;
            DiscoveredPaper paper = new DiscoveredPaper(
                    "coop",
                    cleanTitle,
                    "https://katalogus.coop.hu/" + slug + "/",
                    null,
                    sourceKey,
                    range[0],
                    range[1]);
            byKey.putIfAbsent(sourceKey, new ParsedCatalog(paper, List.of(), List.of()));
        }
        catalogs.addAll(byKey.values());
        return catalogs;
    }

    private static LocalDate[] hungarianDateRange(String text) {
        LocalDate[] range = new LocalDate[] { null, null };
        Matcher matcher = COOP_HUNGARIAN_DATE.matcher(text == null ? "" : text);
        int index = 0;
        while (matcher.find() && index < 2) {
            int month = hungarianMonth(matcher.group(2));
            if (month == 0) {
                continue;
            }
            try {
                range[index++] = LocalDate.of(
                        Integer.parseInt(matcher.group(1)),
                        month,
                        Integer.parseInt(matcher.group(3)));
            } catch (Exception ignored) {
                return new LocalDate[] { null, null };
            }
        }
        return range;
    }

    static String coopCatalogSlug(String region, String title, int year) {
        if (region == null || region.isBlank() || title == null) {
            return null;
        }
        Matcher week = Pattern.compile("(?iu)(\\p{L}+)\\s+(\\d+(?:-\\d+)?)\\.\\s*hét\\s*-\\s*(.+)")
                .matcher(title);
        if (!week.find()) {
            return null;
        }
        String month = HungarianText.normalize(week.group(1)).replace(' ', '-');
        if (month.isBlank()) {
            return null;
        }
        String tail = week.group(3).trim();
        int variantAt = tail.indexOf(" - ");
        String variant = variantAt < 0
                ? ""
                : HungarianText.normalize(tail.substring(variantAt + 3)).replace(' ', '-');
        String slug = "coop-" + region + "-szorolap-" + year + "-" + month + "-" + week.group(2) + "-het";
        if (!variant.isBlank()) {
            slug = slug + "-" + variant;
        }
        return slug;
    }

    private static int hungarianMonth(String word) {
        return switch (HungarianText.normalize(word)) {
            case "januar" -> 1;
            case "februar" -> 2;
            case "marcius" -> 3;
            case "aprilis" -> 4;
            case "majus" -> 5;
            case "junius" -> 6;
            case "julius" -> 7;
            case "augusztus" -> 8;
            case "szeptember" -> 9;
            case "oktober" -> 10;
            case "november" -> 11;
            case "december" -> 12;
            default -> 0;
        };
    }

    public ParsedCatalog parseAuchanIpaper(DiscoveredPaper paper, String html) {
        String source = unescapeEmbeddedUrls(html);
        JsonNode settings = readJsonObject(source, "window.staticSettings");
        List<String> texts = auchanPageTexts(settings);
        int pageCount = Math.max(texts.size(), auchanPageCount(settings, source));
        pageCount = Math.min(Math.max(pageCount, texts.isEmpty() ? 0 : 1), FlyerUrlPolicy.MAX_PDF_PAGES);
        String guid = auchanPaperGuid(source);
        String[] token = auchanPageToken(source);
        List<ParsedPage> pages = new ArrayList<>();
        for (int page = 1; page <= pageCount; page++) {
            String text = page <= texts.size() ? texts.get(page - 1) : "";
            String image = auchanPageImageUrl(guid, page, token);
            pages.add(new ParsedPage(page, image, text));
        }
        String title = paper.title();
        if (settings != null) {
            title = textOr(settings.path("pageTitleUndecorated"), textOr(settings.path("name"), title));
            if (title != null && title.matches("\\d{4}-\\d{2}-\\d{2}-\\d{2}-\\d{2}-.*")) {
                title = formatAuchanTitle(title);
            }
        }
        DiscoveredPaper resolved = new DiscoveredPaper(
                paper.store(),
                title,
                paper.officialUrl(),
                paper.pdfUrl(),
                paper.sourceKey(),
                paper.validFrom(),
                paper.validTo());
        return new ParsedCatalog(resolved, pages, List.of());
    }

    public static boolean isAuchanIpaperUrl(String url) {
        return url != null && url.toLowerCase(Locale.ROOT).contains("reklamujsag.auchan.hu");
    }

    static String unescapeEmbeddedUrls(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        return html.replace("\\u002F", "/")
                .replace("\\u002f", "/")
                .replace("\\u0026", "&")
                .replace("\\/", "/");
    }

    private static LocalDate[] parseAuchanDates(String slug) {
        if (slug == null) {
            return new LocalDate[] { null, null };
        }
        Matcher matcher = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})-(\\d{2})-(\\d{2})").matcher(slug);
        if (matcher.find()) {
            int year = Integer.parseInt(matcher.group(1));
            int fromM = Integer.parseInt(matcher.group(2));
            int fromD = Integer.parseInt(matcher.group(3));
            int toM = Integer.parseInt(matcher.group(4));
            int toD = Integer.parseInt(matcher.group(5));
            int toYear = (toM < fromM) ? year + 1 : year;
            try {
                return new LocalDate[] {
                        LocalDate.of(year, fromM, fromD),
                        LocalDate.of(toYear, toM, toD)
                };
            } catch (Exception ignored) {
            }
        }
        return new LocalDate[] { null, null };
    }

    private static String formatAuchanTitle(String slug) {
        String clean = slug.replaceAll("^\\d{4}-\\d{2}-\\d{2}-\\d{2}-\\d{2}-?", "").toLowerCase(Locale.ROOT);
        if (clean.contains("heti-hipermarket")) {
            return "Auchan Hipermarket";
        }
        if (clean.contains("heti-szupermarket")) {
            return "Auchan Szupermarket";
        }
        if (clean.contains("kedvenc-marka")) {
            return "Auchan Kedvenc márkáink";
        }
        if (clean.contains("nemzetkozi-konyha")) {
            return "Auchan Nemzetközi konyha";
        }
        if (clean.contains("elektronikai")) {
            return "Auchan Elektronikai ajánlatok";
        }
        if (clean.contains("konyhai-eszkoz")) {
            return "Auchan Konyhai eszközök";
        }
        String words = clean.replace('-', ' ').trim();
        if (words.isBlank()) {
            return "Auchan heti ajánlatok";
        }
        return "Auchan " + words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
    }

    private JsonNode readJsonObject(String html, String marker) {
        if (html == null || marker == null) {
            return null;
        }
        int start = html.indexOf(marker);
        if (start < 0) {
            return null;
        }
        int brace = html.indexOf('{', start);
        if (brace < 0) {
            return null;
        }
        String json = extractJsonObject(html, brace);
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String extractJsonObject(String html, int brace) {
        boolean inString = false;
        boolean escape = false;
        int depth = 0;
        for (int i = brace; i < html.length(); i++) {
            char c = html.charAt(i);
            if (inString) {
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return html.substring(brace, i + 1);
                }
            }
        }
        return null;
    }

    private static List<String> auchanPageTexts(JsonNode settings) {
        if (settings == null || !settings.path("pageTexts").isArray()) {
            return List.of();
        }
        List<String> texts = new ArrayList<>();
        for (JsonNode node : settings.path("pageTexts")) {
            texts.add(node.asText("").replace('\u00a0', ' ').trim());
        }
        return texts;
    }

    private static int auchanPageCount(JsonNode settings, String html) {
        if (settings != null && settings.path("pages").isArray() && !settings.path("pages").isEmpty()) {
            return settings.path("pages").size();
        }
        Matcher matcher = Pattern.compile("\"pageCount\"\\s*:\\s*(\\d+)").matcher(html == null ? "" : html);
        if (matcher.find()) {
            return Integer.parseInt(matcher.group(1));
        }
        return 0;
    }

    private static String auchanPaperGuid(String html) {
        if (html == null) {
            return null;
        }
        Matcher matcher = AUCHAN_PAPER_GUID.matcher(html);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String[] auchanPageToken(String html) {
        if (html == null) {
            return null;
        }
        Matcher matcher = AUCHAN_PAGE_TOKEN.matcher(html);
        while (matcher.find()) {
            String path = matcher.group(3);
            if (path.toLowerCase(Locale.ROOT).contains("pages")) {
                String ignore = matcher.group(2) == null ? "" : matcher.group(2);
                return new String[] { matcher.group(1), path, matcher.group(4), ignore };
            }
        }
        return null;
    }

    static String auchanPageImageUrl(String guid, int pageNumber, String[] token) {
        if (guid == null || guid.isBlank() || token == null || token.length < 3 || pageNumber < 1) {
            return null;
        }
        String ignore = token.length > 3 && !token[3].isBlank()
                ? "&token_ignore_params=" + token[3]
                : "";
        return FlyerUrlPolicy.allowedOrNull(
                "https://cdn.ipaper.io/iPaper/Papers/" + guid + "/Pages/" + pageNumber
                        + "/Zoom.jpg?token=" + token[0]
                        + ignore
                        + "&token_path=" + token[1]
                        + "&expires=" + token[2]);
    }

    public List<DiscoveredPaper> pennyWeeklyFallbacks(LocalDate today) {
        WeekFields iso = WeekFields.ISO;
        Map<String, DiscoveredPaper> papers = new LinkedHashMap<>();
        for (int offset = -1; offset <= 1; offset++) {
            LocalDate day = today.plusWeeks(offset);
            DiscoveredPaper paper = pennyRewePaper(
                    day.get(iso.weekBasedYear()),
                    day.get(iso.weekOfWeekBasedYear()));
            papers.putIfAbsent(paper.sourceKey(), paper);
        }
        return new ArrayList<>(papers.values());
    }

    public List<ParsedCatalog> parseTescoGraphql(String json, LocalDate today) {
        List<ParsedCatalog> catalogs = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return catalogs;
        }
        try {
            JsonNode items = objectMapper.readTree(json).path("data").path("leaflets").path("items");
            if (!items.isArray()) {
                return catalogs;
            }
            for (JsonNode item : items) {
                ParsedCatalog catalog = tescoCatalog(item);
                if (catalog == null) {
                    continue;
                }
                if (!isCurrentOrUpcoming(catalog.paper().validFrom(), catalog.paper().validTo(), today)) {
                    continue;
                }
                catalogs.add(catalog);
            }
        } catch (Exception ignored) {
            return catalogs;
        }
        catalogs.sort(Comparator
                .comparingInt((ParsedCatalog catalog) -> tescoKind(tescoTypeOf(catalog.paper())))
                .thenComparing(catalog -> catalog.paper().validFrom(), Comparator.nullsLast(Comparator.naturalOrder())));
        return catalogs;
    }

    public String tescoGraphqlBody(LocalDate today) {
        com.fasterxml.jackson.databind.node.ObjectNode root = objectMapper.createObjectNode();
        root.put("operationName", "getValidLeafletList");
        root.put("query", tescoGraphqlQuery());
        com.fasterxml.jackson.databind.node.ObjectNode variables = root.putObject("variables");
        variables.put("country", "hu");
        variables.put("currentDate", today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toString());
        return root.toString();
    }

    public String tescoGraphqlQuery() {
        return """
                query getValidLeafletList($country: CountryCode!, $currentDate: DateTime!) {
                  leaflets(options: { filter: { country: { eq: $country }, validTo: { after: $currentDate } } }) {
                    items {
                      id slug promoP1Name leafletUrl country validFrom validTo type
                      pages { pagePNG }
                    }
                    totalItems
                  }
                }
                """;
    }

    static int tescoPageNumber(String imageUrl, int fallback) {
        if (imageUrl != null) {
            Matcher matcher = Pattern.compile("\\.(\\d+)\\.jpe?g(?:\\?|$)", Pattern.CASE_INSENSITIVE).matcher(imageUrl);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
        }
        return fallback;
    }

    private ParsedCatalog tescoCatalog(JsonNode item) {
        String type = item.path("type").asText("");
        String folder = tescoFolder(type);
        if (folder == null) {
            return null;
        }
        String slug = item.path("slug").asText("");
        if (slug.isBlank()) {
            return null;
        }
        LocalDate from = tescoDate(item.path("validFrom").asText(null));
        LocalDate to = tescoDate(item.path("validTo").asText(null));
        String official = "https://www.tesco.hu/akciok/katalogusok/" + folder + "/" + slug + "/1";
        String pdf = FlyerUrlPolicy.allowedOrNull(textOr(item.path("leafletUrl"), null));
        String id = item.path("id").asText(slug);
        DiscoveredPaper paper = new DiscoveredPaper(
                "tesco",
                tescoTitle(type),
                official,
                pdf,
                "tesco:" + type + ":" + (from == null ? id : from),
                from,
                to
        );
        List<ParsedPage> pages = new ArrayList<>();
        JsonNode pageNodes = item.path("pages");
        if (pageNodes.isArray()) {
            int index = 1;
            for (JsonNode page : pageNodes) {
                String image = FlyerUrlPolicy.allowedOrNull(textOr(page.path("pagePNG"), null));
                if (image == null) {
                    continue;
                }
                pages.add(new ParsedPage(tescoPageNumber(image, index), image, ""));
                index++;
            }
        }
        pages.sort(Comparator.comparingInt(ParsedPage::pageNumber));
        return new ParsedCatalog(paper, pages, List.of());
    }

    static String tescoFolder(String type) {
        return switch (type == null ? "" : type.toUpperCase()) {
            case "HM" -> "hipermarket";
            case "SM" -> "szupermarket";
            case "CAT" -> "katalogus";
            default -> null;
        };
    }

    static String tescoTitle(String type) {
        return switch (type == null ? "" : type.toUpperCase()) {
            case "HM" -> "Tesco Hipermarket";
            case "SM" -> "Tesco Szupermarket";
            case "CAT" -> "Tesco Katalógus";
            default -> "Tesco újság";
        };
    }

    static int tescoKind(String type) {
        return switch (type == null ? "" : type.toUpperCase()) {
            case "HM" -> 0;
            case "SM" -> 1;
            case "CAT" -> 2;
            default -> 9;
        };
    }

    static String tescoTypeOf(DiscoveredPaper paper) {
        if (paper.sourceKey() != null) {
            String[] parts = paper.sourceKey().split(":");
            if (parts.length >= 2) {
                return parts[1];
            }
        }
        return "";
    }

    private static LocalDate tescoDate(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.of("Europe/Budapest")).toLocalDate();
        } catch (Exception ignored) {
            try {
                return Instant.parse(iso).atZone(ZoneId.of("Europe/Budapest")).toLocalDate();
            } catch (Exception ignoredAgain) {
                return null;
            }
        }
    }

    public ParsedCatalog parsePennyLeaflet(DiscoveredPaper paper, String html) {
        String title = extractPennyTitle(html);
        if (title.isBlank()) {
            title = paper.title();
        }
        List<String> paragraphs = extractPennyParagraphs(html);
        int pageCount = Math.max(countPennyPages(html), paragraphs.size());
        List<ParsedPage> pages = new ArrayList<>();
        List<ParsedProduct> products = new ArrayList<>();
        for (int page = 1; page <= pageCount; page++) {
            String text = page <= paragraphs.size()
                    ? paragraphs.get(page - 1)
                    : page == 1 ? extractPennyPageText(html) : "";
            pages.add(new ParsedPage(page, pennyPageImageUrl(paper.officialUrl(), page), text));
            products.addAll(extractProductNames(text, page));
        }
        LocalDate validTo = pennyValidTo(title, paper.validFrom(), paper.validTo());
        DiscoveredPaper resolved = new DiscoveredPaper(
                paper.store(),
                title,
                paper.officialUrl(),
                paper.pdfUrl(),
                paper.sourceKey(),
                paper.validFrom(),
                validTo);
        return new ParsedCatalog(resolved, pages, products);
    }

    private static LocalDate pennyValidTo(String title, LocalDate validFrom, LocalDate validTo) {
        if (title == null || validFrom == null) {
            return validTo;
        }
        Matcher span = PENNY_WEEK_SPAN.matcher(title);
        if (!span.find()) {
            return validTo;
        }
        int endWeek = Integer.parseInt(span.group(2));
        int year = validFrom.get(WeekFields.ISO.weekBasedYear());
        LocalDate endThursday = isoWeekThursday(year, endWeek);
        if (endThursday.isBefore(validFrom)) {
            endThursday = isoWeekThursday(year + 1, endWeek);
        }
        LocalDate end = endThursday.plusDays(6);
        return validTo == null || end.isAfter(validTo) ? end : validTo;
    }

    public int countPennyPages(String html) {
        if (html == null || html.isBlank()) {
            return 0;
        }
        int max = 0;
        Matcher matcher = PENNY_PAGE_LINK.matcher(html);
        while (matcher.find()) {
            max = Math.max(max, Integer.parseInt(matcher.group(1)));
        }
        if (max == 0 && looksLikePennyLeaflet(html)) {
            return 1;
        }
        return Math.min(max, PENNY_MAX_PAGES);
    }

    public String pennyPageRelPath(String html, int pageNumber) {
        if (pageNumber <= 1) {
            return "";
        }
        if (html != null) {
            Matcher matcher = PENNY_PAGE_LINK.matcher(html);
            while (matcher.find()) {
                if (Integer.parseInt(matcher.group(1)) == pageNumber && matcher.group(2) != null) {
                    return matcher.group(1) + "-" + matcher.group(2) + "/";
                }
            }
        }
        return pageNumber + "/";
    }

    public String extractPennyTitle(String html) {
        if (html == null) {
            return "";
        }
        Matcher title = PENNY_TITLE.matcher(html);
        if (title.find()) {
            String value = htmlUnescape(title.group(1)).replaceAll("(?i)\\s*-\\s*page\\s+\\d+.*", "").trim();
            if (!value.isBlank()) {
                return value;
            }
        }
        Matcher fb = PENNY_FB_TITLE.matcher(html);
        if (fb.find()) {
            return htmlUnescape(fb.group(1)).trim();
        }
        return "";
    }

    public String extractPennyPageText(String html) {
        List<String> paragraphs = extractPennyParagraphs(html);
        if (!paragraphs.isEmpty()) {
            return paragraphs.getFirst();
        }
        return flattenPennyHtml(html);
    }

    public List<String> extractPennyParagraphs(String html) {
        if (html == null || html.isBlank() || html.contains("Code injection detected")) {
            return List.of();
        }
        String source = html;
        Matcher container = PENNY_TEXT.matcher(html);
        if (container.find()) {
            source = container.group(1);
        }
        source = source.replaceAll("(?is)<p class=\"powered-by\".*", "");
        List<String> paragraphs = new ArrayList<>();
        Matcher paragraph = Pattern.compile("(?is)<p(?![^>]*powered-by)[^>]*>(.*?)</p>").matcher(source);
        while (paragraph.find()) {
            String text = flattenPennyHtml(paragraph.group(1));
            if (!text.isBlank()) {
                paragraphs.add(text);
            }
        }
        return paragraphs;
    }

    private static String flattenPennyHtml(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String inner = html
                .replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<br\\s*/?>", "\n")
                .replaceAll("(?is)</(?:p|h[1-6]|div|li|tr|dt|dd)>", "\n")
                .replaceAll("(?s)<[^>]+>", " ");
        return htmlUnescape(inner)
                .replaceAll("[\\t\\x0B\\f\\r ]+", " ")
                .replaceAll(" *\\n *", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    public static String pennyPageImageUrl(String leafletUrl, int pageNumber) {
        if (leafletUrl == null || leafletUrl.isBlank()) {
            return null;
        }
        String base = leafletUrl.endsWith("/") ? leafletUrl : leafletUrl + "/";
        return base + "files/assets/common/page-html5-substrates/page"
                + String.format("%04d", pageNumber) + "_5.jpg";
    }

    public static String sharperPennyPhoto(String imageUrl) {
        List<String> candidates = pennyPhotoCandidates(imageUrl);
        return candidates.isEmpty() ? imageUrl : candidates.getFirst();
    }

    public static List<String> pennyPhotoCandidates(String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) {
            return List.of();
        }
        if (!imageUrl.contains("page-html5-substrates/page")) {
            return List.of(imageUrl);
        }
        Matcher matcher = Pattern.compile("(page\\d{4}_)\\d+(\\.jpe?g)", Pattern.CASE_INSENSITIVE).matcher(imageUrl);
        if (!matcher.find()) {
            return List.of(imageUrl);
        }
        String head = imageUrl.substring(0, matcher.start());
        String tail = imageUrl.substring(matcher.end());
        List<String> urls = new ArrayList<>();
        for (int tier = 5; tier >= 2; tier--) {
            urls.add(head + matcher.group(1) + tier + matcher.group(2) + tail);
        }
        if (!urls.contains(imageUrl)) {
            urls.add(imageUrl);
        }
        return urls;
    }

    public static String pennyTextLayerUrl(String imageUrl) {
        if (imageUrl == null || !imageUrl.contains("page-html5-substrates/page")) {
            return null;
        }
        return imageUrl
                .replace("page-html5-substrates/", "page-textlayers/")
                .replaceFirst("page(\\d{4})_\\d+\\.jpe?g$", "page$1_1.png");
    }

    public static boolean looksLikePennyLeaflet(String html) {
        if (html == null || html.length() < 200) {
            return false;
        }
        String lower = html.toLowerCase();
        return lower.contains("flippingbook")
                || lower.contains("fbinit")
                || lower.contains("page-html5-substrates")
                || lower.contains("rekl&#225;m")
                || lower.contains("reklámújság");
    }

    public static boolean isPennyReweUrl(String url) {
        return url != null && url.toLowerCase().contains("files.rewe.co.at/pennyintleaflet");
    }

    public ParsedCatalog parsePublitas(DiscoveredPaper paper, String dataJson, String spreadsJson) {
        return parsePublitas(paper, dataJson, spreadsJson,
                List.of("at800", "at600", "at1000", "at1200", "at200", "at1600"));
    }

    public ParsedCatalog parsePublitas(
            DiscoveredPaper paper, String dataJson, String spreadsJson, List<String> imageSizes) {
        List<ParsedPage> pages = new ArrayList<>();
        List<ParsedProduct> products = new ArrayList<>();
        String pdfUrl = paper.pdfUrl();
        String title = paper.title();
        LocalDate from = paper.validFrom();
        LocalDate to = paper.validTo();
        try {
            if (dataJson != null && !dataJson.isBlank()) {
                JsonNode data = objectMapper.readTree(dataJson);
                title = textOr(data.path("config").path("publicationTitle"), title);
                String downloaded = textOr(data.path("config").path("downloadPdfUrl"), null);
                if (FlyerUrlPolicy.isAllowed(downloaded)) {
                    pdfUrl = downloaded;
                } else if (!FlyerUrlPolicy.isAllowed(pdfUrl)) {
                    pdfUrl = null;
                }
                LocalDate[] range = parseDates(title + " " + textOr(data.path("config").path("description"), ""));
                if (range[0] != null) {
                    from = range[0];
                }
                if (range[1] != null) {
                    to = range[1];
                }
            }
            if (spreadsJson != null && !spreadsJson.isBlank()) {
                JsonNode root = objectMapper.readTree(spreadsJson);
                JsonNode spreads = root.has("spreads") ? root.get("spreads") : root;
                if (spreads.isArray()) {
                    int fallbackPage = 1;
                    for (JsonNode spread : spreads) {
                        JsonNode spreadPages = spread.path("pages");
                        if (spreadPages.isArray()) {
                            for (JsonNode page : spreadPages) {
                                int number = page.path("number").asInt(page.path("pageNumber").asInt(fallbackPage));
                                String image = firstImage(page, paper.officialUrl(), imageSizes);
                                String text = collectText(page);
                                pages.add(new ParsedPage(number, image, text));
                                collectProducts(page, number, products, paper.officialUrl());
                                fallbackPage = number + 1;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Keep whatever was parsed; callers still persist metadata.
        }
        DiscoveredPaper resolved = new DiscoveredPaper(
                paper.store(), title, paper.officialUrl(), pdfUrl, paper.sourceKey(), from, to);
        return new ParsedCatalog(resolved, pages, products);
    }

    // --- Products ---
    public List<ParsedProduct> extractHtmlProducts(String html) {
        Map<String, ParsedProduct> products = new LinkedHashMap<>();
        if (html == null) {
            return List.of();
        }
        Matcher jsonLd = JSON_LD.matcher(html);
        while (jsonLd.find()) {
            try {
                JsonNode node = objectMapper.readTree(jsonLd.group(1));
                collectJsonLdProducts(node, products);
            } catch (Exception ignored) {
                // Skip broken JSON-LD blocks.
            }
        }
        Matcher matcher = PENNY_PRODUCT.matcher(html);
        while (matcher.find() && products.size() < 400) {
            String name = matcher.group(1).replaceAll("\\s+", " ").trim();
            if (name.length() < 3 || name.contains("{") || name.contains("http") || isWeakProductName(name)) {
                continue;
            }
            products.putIfAbsent(HungarianText.normalize(name), new ParsedProduct(name, 1, null));
        }
        return new ArrayList<>(products.values());
    }

    public List<ParsedProduct> extractProductNames(String text, int pageNumber) {
        LinkedHashMap<String, ParsedProduct> products = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return List.of();
        }
        text = clipConcatenatedPennyLeaflet(text);
        for (String rawLine : prepareFlyerText(text).split("\\R")) {
            addNamedProduct(products, stripPrices(rawLine), pageNumber);
            if (products.size() >= 80) {
                break;
            }
        }
        return keepPresentableProducts(new ArrayList<>(products.values()));
    }

    public List<ParsedProduct> extractProductNamesFromLayout(List<TextRun> runs, int pageNumber) {
        if (runs == null || runs.isEmpty()) {
            return List.of();
        }
        LinkedHashMap<String, ParsedProduct> products = new LinkedHashMap<>();
        for (TextRun token : mergeLayoutTokens(runs)) {
            if (isLayoutNameToken(token)) {
                addNamedProduct(products, token.text(), pageNumber);
            }
            if (products.size() >= 80) {
                break;
            }
        }
        return keepPresentableProducts(new ArrayList<>(products.values()));
    }

    public static boolean shouldReplaceStoredProducts(List<String> storedNames, List<ParsedProduct> parsed) {
        if (parsed == null || parsed.isEmpty()) {
            return false;
        }
        if (storedNames == null || storedNames.isEmpty()) {
            return true;
        }
        java.util.Set<String> storedKeys = new java.util.LinkedHashSet<>();
        storedNames.forEach(name -> storedKeys.add(HungarianText.normalize(name)));
        java.util.Set<String> parsedKeys = new java.util.LinkedHashSet<>();
        parsed.forEach(product -> parsedKeys.add(HungarianText.normalize(product.name())));
        return !storedKeys.equals(parsedKeys);
    }

    public static boolean isCurrentlyValid(LocalDate from, LocalDate to, LocalDate today) {
        if (today == null) {
            return true;
        }
        if (from != null && from.isAfter(today)) {
            return false;
        }
        if (to != null && to.isBefore(today)) {
            return false;
        }
        return true;
    }

    public static boolean isCurrentOrUpcoming(LocalDate from, LocalDate to, LocalDate today) {
        if (today == null) {
            return true;
        }
        if (to != null && to.isBefore(today)) {
            return false;
        }
        return from == null || !from.isAfter(today.plusDays(8));
    }

    public LocalDate[] parseDates(String text) {
        LocalDate[] range = new LocalDate[2];
        if (text == null) {
            return range;
        }
        Matcher matcher = ISO_DATE.matcher(text.replace('.', '-'));
        int i = 0;
        while (matcher.find() && i < 2) {
            try {
                range[i++] = LocalDate.parse(matcher.group().replace('.', '-'));
            } catch (Exception ignored) {
            }
        }
        return range;
    }

    private void collectJsonLdProducts(JsonNode node, Map<String, ParsedProduct> products) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isArray()) {
            node.forEach(child -> collectJsonLdProducts(child, products));
            return;
        }
        String type = node.path("@type").asText("");
        if ("Product".equalsIgnoreCase(type) || "Offer".equalsIgnoreCase(type)) {
            String name = textOr(node.path("name"), "");
            if (!name.isBlank()) {
                products.putIfAbsent(HungarianText.normalize(name), new ParsedProduct(name, 1, null));
            }
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                if (entry.getValue().isContainerNode()) {
                    collectJsonLdProducts(entry.getValue(), products);
                }
            });
        }
    }

    private void collectProducts(JsonNode page, int pageNumber, List<ParsedProduct> products, String officialUrl) {
        page.findValues("products").forEach(list -> {
            if (!list.isArray()) {
                return;
            }
            for (JsonNode product : list) {
                String name = textOr(product.path("title"), textOr(product.path("name"), ""));
                if (name.isBlank() || isWeakProductName(name)) {
                    continue;
                }
                String image = resolveAssetUrl(
                        officialUrl, textOr(product.path("image"), textOr(product.path("image_link"), null)));
                products.add(new ParsedProduct(name, pageNumber, image));
            }
        });
        page.findValues("hotspots").forEach(list -> {
            if (!list.isArray()) {
                return;
            }
            for (JsonNode hotspot : list) {
                collectProducts(hotspot, pageNumber, products, officialUrl);
            }
        });
    }

    private String collectText(JsonNode page) {
        StringBuilder text = new StringBuilder();
        appendText(page.path("text"), text);
        appendText(page.path("ocrText"), text);
        return text.toString().trim();
    }

    private void appendText(JsonNode node, StringBuilder text) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }
        if (node.isTextual()) {
            String value = node.asText().replace('\u00a0', ' ').trim();
            if (!value.isEmpty()) {
                if (!text.isEmpty()) {
                    text.append(value.contains("\n") || text.toString().endsWith("\n") ? '\n' : ' ');
                }
                text.append(value);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (!text.isEmpty() && text.charAt(text.length() - 1) != '\n') {
                    text.append('\n');
                }
                appendText(child, text);
            }
        } else if (node.isObject()) {
            node.forEach(child -> appendText(child, text));
        }
    }

    private String firstImage(JsonNode page, String officialUrl, List<String> imageSizes) {
        String direct = resolveAssetUrl(officialUrl, textOr(page.path("image"), textOr(page.path("url"), null)));
        if (direct != null) {
            return direct;
        }
        JsonNode images = page.path("images");
        List<String> sizes = imageSizes == null || imageSizes.isEmpty()
                ? List.of("at800", "at600", "at1000", "at1200", "at200", "at1600")
                : imageSizes;
        for (String key : sizes) {
            String found = resolveAssetUrl(officialUrl, textOr(images.path(key), null));
            if (found != null) {
                return found;
            }
        }
        return resolveAssetUrl(officialUrl, textOr(page.path("screenshot"), null));
    }

    static String resolveAssetUrl(String officialUrl, String asset) {
        if (asset == null || asset.isBlank()) {
            return null;
        }
        String trimmed = asset.trim();
        if (trimmed.startsWith("//")) {
            trimmed = "https:" + trimmed;
        }
        try {
            java.net.URI resolved;
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                resolved = java.net.URI.create(trimmed);
            } else if (officialUrl == null || officialUrl.isBlank()) {
                return null;
            } else {
                resolved = java.net.URI.create(officialUrl).resolve(trimmed);
            }
            if (!"https".equalsIgnoreCase(resolved.getScheme()) || resolved.getHost() == null) {
                return null;
            }
            return FlyerUrlPolicy.allowedOrNull(resolved.toString());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static LocalDate isoDate(JsonNode node, LocalDate fallback) {
        String value = textOr(node, "");
        if (value.length() < 10) {
            return fallback;
        }
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static String withoutQuery(String url) {
        if (url == null) {
            return null;
        }
        int query = url.indexOf('?');
        return query < 0 ? url : url.substring(0, query);
    }

    private static String textOr(JsonNode node, String fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return fallback;
        }
        String value = node.asText("");
        return value.isBlank() ? fallback : value;
    }

    private static String humanizeSlug(String slug) {
        return slug.replace('_', ' ').replace('-', ' ').trim();
    }

    private void addSparCatalogMatches(Map<String, DiscoveredPaper> papers, Matcher matcher) {
        while (matcher.find()) {
            addSparCatalog(papers, matcher.group(1), matcher.group(2));
        }
    }

    private void addSparCatalog(Map<String, DiscoveredPaper> papers, String brand, String slug) {
        if (brand == null || slug == null || slug.length() < 8) {
            return;
        }
        String brandKey = brand.toLowerCase();
        try {
            LocalDate start = LocalDate.parse("20" + slug.substring(0, 6), DateTimeFormatter.ofPattern("yyyyMMdd"));
            String title = switch (brandKey) {
                case "interspar" -> "INTERSPAR szórólap";
                case "spar-market" -> "SPAR Market";
                default -> "SPAR szórólap";
            };
            String slugTail = slug.substring(7);
            if (!isWeeklySparSlug(brandKey, slugTail)) {
                return;
            }
            papers.putIfAbsent(sparSourceKey(brandKey, start), sparCatalogPaper(brandKey, start, slugTail, title));
        } catch (Exception ignored) {
            // Ignore malformed catalogue slugs.
        }
    }

    private DiscoveredPaper sparCatalogPaper(String brand, LocalDate start, String slugTail, String title) {
        String yyMMdd = start.format(DateTimeFormatter.ofPattern("yyMMdd"));
        String official = "https://www.spar.hu/ajanlatok/" + brand + "/" + yyMMdd + "-" + slugTail;
        String pdf = sparPdfCandidates(brand, start).getFirst();
        return new DiscoveredPaper(
                "spar",
                title,
                official,
                pdf,
                sparSourceKey(brand, start),
                start,
                start.plusDays(6)
        );
    }

    public List<String> sparPdfCandidates(String brand, LocalDate start) {
        String mmdd = start.format(DateTimeFormatter.ofPattern("MMdd"));
        String folder = "https://www.spar.hu/content/dam/sparhuwebsite/_flyers/"
                + start.format(DateTimeFormatter.ofPattern("yyyy/MMdd")) + "/";
        return switch (brand) {
            case "interspar" -> List.of(
                    folder + "interspar-szorolap" + mmdd + "p.pdf",
                    folder + "interspar-szorolap-" + mmdd + "p.pdf"
            );
            case "spar-market" -> List.of(
                    folder + "spar-market-cityspar" + mmdd + ".pdf",
                    folder + "spar-market-" + mmdd + "p.pdf"
            );
            default -> List.of(
                    folder + "spar-szorolap-" + mmdd + "p.pdf",
                    folder + "spar-szorolap" + mmdd + "p.pdf"
            );
        };
    }

    static String sparBrandOf(DiscoveredPaper paper) {
        if (paper.sourceKey() != null) {
            String[] parts = paper.sourceKey().split(":");
            if (parts.length >= 2 && !parts[1].isBlank()) {
                return parts[1];
            }
        }
        return "spar";
    }

    private static boolean isWeeklySparSlug(String brand, String slugTail) {
        if (brand == null || slugTail == null || isNonWeeklySpar(slugTail)) {
            return false;
        }
        String tail = slugTail.toLowerCase();
        return switch (brand.toLowerCase()) {
            case "spar" -> tail.matches("\\d+-spar-szorolap(?:-p)?");
            case "interspar" -> tail.matches("\\d+-interspar-szorolap(?:-p)?");
            case "spar-market" -> tail.matches("\\d+-spar-market-city-spar");
            default -> false;
        };
    }

    private static boolean isNonWeeklySpar(String value) {
        String lower = value.toLowerCase();
        return lower.contains("partner") || lower.contains("nyitas") || lower.contains("megujulas")
                || lower.contains("hatosagi") || lower.contains("letenye") || lower.contains("paks")
                || lower.contains("allat") || lower.contains("bor-") || lower.contains("katalogus")
                || lower.contains("torokbalint") || lower.contains("uzlet");
    }

    private static String sparSourceKey(String brand, LocalDate start) {
        return "spar:" + brand + ":" + start;
    }

    private void addSparMatches(Map<String, DiscoveredPaper> papers, Matcher matcher, LocalDate today) {
        while (matcher.find()) {
            addSparPaper(papers, matcher.group(1), today);
        }
    }

    private void addSparPaper(Map<String, DiscoveredPaper> papers, String path, LocalDate start) {
        String file = path.substring(path.lastIndexOf('/') + 1).toLowerCase();
        if (isNonWeeklySpar(file)) {
            return;
        }
        String brand = sparBrandFromFile(file);
        if (brand == null) {
            return;
        }
        LocalDate from = start;
        Matcher folder = Pattern.compile("/(20\\d{2})/(\\d{4})/").matcher(path);
        if (folder.find()) {
            try {
                from = LocalDate.parse(folder.group(1) + folder.group(2), DateTimeFormatter.ofPattern("yyyyMMdd"));
            } catch (Exception ignored) {
                from = start;
            }
        }
        String pdfUrl = "https://www.spar.hu" + path;
        DiscoveredPaper incoming = sparCatalogPaper(brand, from, sparSlugTail(brand), sparTitle(brand));
        incoming = new DiscoveredPaper(
                incoming.store(),
                incoming.title(),
                incoming.officialUrl(),
                pdfUrl,
                incoming.sourceKey(),
                incoming.validFrom(),
                incoming.validTo());
        papers.merge(incoming.sourceKey(), incoming, (existing, next) -> new DiscoveredPaper(
                existing.store(),
                existing.title(),
                existing.officialUrl(),
                next.pdfUrl(),
                existing.sourceKey(),
                existing.validFrom(),
                existing.validTo()));
    }

    private static String sparBrandFromFile(String file) {
        if (file.contains("interspar")) {
            return "interspar";
        }
        if (file.contains("spar-market")) {
            return "spar-market";
        }
        if (file.contains("spar-szorolap") || file.contains("szorolap")) {
            return "spar";
        }
        return null;
    }

    private static String sparSlugTail(String brand) {
        return switch (brand) {
            case "interspar" -> "2-interspar-szorolap";
            case "spar-market" -> "3-spar-market-city-spar";
            default -> "1-spar-szorolap";
        };
    }

    private static String sparTitle(String brand) {
        return switch (brand) {
            case "interspar" -> "INTERSPAR szórólap";
            case "spar-market" -> "SPAR Market";
            default -> "SPAR szórólap";
        };
    }

    private static List<DiscoveredPaper> keepCurrentOrUpcoming(
            java.util.Collection<DiscoveredPaper> papers, LocalDate today) {
        List<DiscoveredPaper> kept = new ArrayList<>();
        for (DiscoveredPaper paper : papers) {
            if (isCurrentOrUpcoming(paper.validFrom(), paper.validTo(), today)) {
                kept.add(paper);
            }
        }
        return kept;
    }

    private DiscoveredPaper aldiPaper(String slug, String url, LocalDate today) {
        LocalDate[] range = aldiValidity(slug, today);
        return new DiscoveredPaper(
                "aldi",
                humanizeSlug(slug),
                url,
                null,
                "aldi:" + slug,
                range[0],
                range[1]
        );
    }

    static LocalDate[] aldiValidity(String slug, LocalDate today) {
        if (slug != null) {
            Matcher ymd = Pattern.compile("(20\\d{2})_(\\d{2})_(\\d{2})").matcher(slug);
            if (ymd.find()) {
                LocalDate from = LocalDate.of(
                        Integer.parseInt(ymd.group(1)),
                        Integer.parseInt(ymd.group(2)),
                        Integer.parseInt(ymd.group(3)));
                return new LocalDate[] { from, from.plusDays(6) };
            }
            Matcher kw = Pattern.compile("(20\\d{2}).*?kw(\\d{1,2})").matcher(slug);
            if (kw.find()) {
                LocalDate thursday = isoWeekThursday(Integer.parseInt(kw.group(1)), Integer.parseInt(kw.group(2)));
                return new LocalDate[] { thursday, thursday.plusDays(6) };
            }
            Matcher het = Pattern.compile("(?:^|_)(\\d{1,2})_het(?:_|$)").matcher(slug);
            if (het.find()) {
                int year = today.get(WeekFields.ISO.weekBasedYear());
                LocalDate thursday = isoWeekThursday(year, Integer.parseInt(het.group(1)));
                return new LocalDate[] { thursday, thursday.plusDays(6) };
            }
        }
        return new LocalDate[] { today.minusDays(3), today.plusDays(4) };
    }

    static LocalDate isoWeekThursday(int weekBasedYear, int week) {
        return LocalDate.of(weekBasedYear, 1, 4)
                .with(WeekFields.ISO.weekOfWeekBasedYear(), week)
                .with(DayOfWeek.THURSDAY);
    }

    private DiscoveredPaper pennyRewePaper(int year, int week) {
        return pennyRewePaper(year + String.format("%02d", week));
    }

    private DiscoveredPaper pennyRewePaper(String folder) {
        String stamp = folder.substring(0, 6);
        int year = Integer.parseInt(stamp.substring(0, 4));
        int week = Integer.parseInt(stamp.substring(4));
        LocalDate thursday = isoWeekThursday(year, week);
        return new DiscoveredPaper(
                "penny",
                "PENNY " + week + ". heti reklámújság",
                "https://files.rewe.co.at/PennyIntLeaflet/HU/" + folder + "/",
                null,
                "penny:rewe:" + stamp,
                thursday,
                thursday.plusDays(6)
        );
    }

    static String htmlUnescape(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Matcher matcher = HTML_ENTITY.matcher(raw);
        StringBuilder decoded = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(
                    decoded,
                    Matcher.quoteReplacement(Character.toString(Integer.parseInt(matcher.group(1)))));
        }
        matcher.appendTail(decoded);
        return decoded.toString()
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    static String clipConcatenatedPennyLeaflet(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        Matcher marker = Pattern.compile("(?iu)\\bpenny\\.hu\\s+\\d+").matcher(text);
        if (marker.find() && marker.start() > 40) {
            return text.substring(0, marker.start()).trim();
        }
        return text;
    }

    private static String prepareFlyerText(String text) {
        String prepared = text.replace('\u00a0', ' ');
        prepared = coalesceSplitPrices(prepared);
        prepared = insertBreaksAfter(WEIGHT_TOKEN, prepared);
        prepared = insertBreaksAfter(PRICE_TOKEN, prepared);
        return prepared;
    }

    private static String coalesceSplitPrices(String text) {
        String[] raw = text.split("\\R", -1);
        List<String> lines = new ArrayList<>();
        for (String line : raw) {
            lines.add(line.replace('\u00a0', ' ').replaceAll("[\\t ]+", " ").trim());
        }
        List<Integer> numbers = new ArrayList<>();
        List<Integer> fts = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.matches("\\d{2,4}") || line.matches("\\d{1,3}[ .]\\d{3}")) {
                numbers.add(i);
            } else if (line.matches("(?i)Ft(?:/[\\p{L}0-9]+)?")) {
                fts.add(i);
            }
        }
        if (fts.isEmpty() || numbers.isEmpty()) {
            return String.join("\n", lines);
        }
        if (numbers.size() == fts.size() * 2) {
            for (int i = 0; i < fts.size(); i++) {
                String ft = lines.get(fts.get(i));
                int first = numbers.get(i * 2);
                int second = numbers.get(i * 2 + 1);
                lines.set(first, lines.get(first) + " " + ft);
                lines.set(second, lines.get(second) + " " + ft);
                lines.set(fts.get(i), "");
            }
        } else {
            int n = Math.min(numbers.size(), fts.size());
            for (int i = 0; i < n; i++) {
                int numberAt = numbers.get(i);
                int ftAt = fts.get(i);
                lines.set(numberAt, lines.get(numberAt) + " " + lines.get(ftAt));
                lines.set(ftAt, "");
            }
        }
        return String.join("\n", lines);
    }

    private static int wordCount(String name) {
        if (name == null || name.isBlank()) {
            return 0;
        }
        return name.trim().split("\\s+").length;
    }

    private static List<TextRun> mergeLayoutTokens(List<TextRun> runs) {
        List<TextRun> sorted = new ArrayList<>(runs);
        sorted.sort(Comparator
                .comparingDouble((TextRun run) -> Math.round(run.y() / 3f) * 3)
                .thenComparingDouble(TextRun::x));
        List<TextRun> tokens = new ArrayList<>();
        TextRun current = null;
        for (TextRun run : sorted) {
            String piece = run.text() == null ? "" : run.text().replace('\u00a0', ' ').trim();
            if (piece.isBlank()) {
                continue;
            }
            if (current == null) {
                current = new TextRun(run.x(), run.y(), run.width(), run.height(), piece, run.font(), run.fontSize());
                continue;
            }
            boolean sameLine = Math.abs(run.y() - current.y()) <= 5;
            float gap = run.x() - (current.x() + current.width());
            if (sameLine && gap >= -2 && gap <= 10) {
                float right = Math.max(current.x() + current.width(), run.x() + run.width());
                float bottom = Math.max(current.y() + current.height(), run.y() + run.height());
                String joiner = shouldJoinWithSpace(current.text(), piece, gap) ? " " : "";
                current = new TextRun(
                        current.x(),
                        Math.min(current.y(), run.y()),
                        right - current.x(),
                        bottom - Math.min(current.y(), run.y()),
                        current.text() + joiner + piece,
                        current.font(),
                        current.fontSize());
            } else {
                tokens.add(current);
                current = new TextRun(run.x(), run.y(), run.width(), run.height(), piece, run.font(), run.fontSize());
            }
        }
        if (current != null) {
            tokens.add(current);
        }
        return tokens;
    }

    private static boolean isLayoutNameToken(TextRun token) {
        if (token == null || token.text() == null || PRICE_TOKEN.matcher(token.text()).find()) {
            return false;
        }
        if (isSkippableLine(token.text()) || isQuantityBadge(token.text()) || isJunkPricedLine(token.text())
                || isSloganName(token.text())) {
            return false;
        }
        String name = cleanProductName(token.text());
        return !name.isBlank() && looksLikeProductName(name) && !isDescriptionFragment(name)
                && !isWeakProductName(name);
    }

    private static String insertBreaksAfter(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group() + "\n"));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static void addNamedProduct(Map<String, ParsedProduct> products, String raw, int pageNumber) {
        String name = cleanProductName(raw);
        if (name.isBlank() || isSkippableLine(name) || !looksLikeProductName(name)
                || isDescriptionFragment(name) || isWeakProductName(name) || isSloganName(name)) {
            return;
        }
        products.putIfAbsent(HungarianText.normalize(name), new ParsedProduct(name, pageNumber, null));
    }

    private static String stripPrices(String line) {
        if (line == null) {
            return "";
        }
        return PRICE_TOKEN.matcher(line.replace('\u00a0', ' '))
                .replaceAll(" ")
                .replaceAll("[\\t ]+", " ")
                .trim();
    }

    private static boolean isSkippableLine(String line) {
        if (isWeightOrUnitLine(line) || ARTICLE_NUMBER.matcher(line).matches()) {
            return true;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        if (isDisclaimerLine(lower)) {
            return true;
        }
        return lower.matches("(?iu)^(?:csak|akció%?|szuper\\s*ár!?|el[oöő]sz[oöő]r(?:\\s+nálunk!?)?|bbq|spórolás)$")
                || line.matches("(?i)^/?(?:csomag|doboz|darab|kg|db|l)$")
                || isJunkPricedLine(line)
                || isSloganName(line)
                || isDescriptionFragment(line);
    }

    private static boolean isJunkPricedLine(String line) {
        if (line == null || line.isBlank()) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        return isDateLeadIn(lower) || lower.matches("(?iu)^\\d+\\s*(?:liter|l)\\b.*");
    }

    private static boolean isQuantityBadge(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        return lower.contains("db-tól")
                || lower.contains("db-től")
                || lower.contains("cs.-tól")
                || lower.startsWith("frissen sütve")
                || lower.matches("(?iu)^\\d+\\s*(?:db|cs\\.?|darab)[- .]*t[oóöő]l$");
    }

    private static boolean isDateLeadIn(String lower) {
        return lower.matches(
                "(?iu)^\\d{1,2}\\s*[.]?\\s*\\d{1,2}\\s*[.]?.*(?:szerda|csütörtök|péntek|szombat|vasárnap|hétfő|kedd).*")
                || lower.matches(
                "(?iu)^\\d{1,2}\\s+\\d{1,2}\\s*[.]?\\s*[-.,]*\\s*\\d{1,2}\\s*[.]?.*(?:szerda|csütörtök|péntek|szombat|vasárnap|hétfő|kedd).*");
    }

    private static boolean isWeightOrUnitLine(String line) {
        String compact = line.replace(" ", "");
        if (WEIGHT_LINE.matcher(line).matches() || WEIGHT_LINE.matcher(compact).matches()) {
            return true;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        return lower.matches("(?iu)^(?:1\\s*kg|frissen sütve\\b.*|db[- ]*t[oóöő]l)$");
    }

    private static boolean isDisclaimerLine(String lower) {
        return lower.contains("nem kapható")
                || lower.contains("áruházunkban")
                || lower.contains("kártya")
                || lower.contains("clubcard")
                || lower.contains("bizalomkártya")
                || lower.contains("szuper ár")
                || lower.contains("flippingbook")
                || lower.contains("újdonság")
                || lower.contains("ajánlat")
                || lower.contains("kártyá")
                || lower.contains("supershop")
                || lower.contains("készlet tart")
                || lower.contains("érvényes")
                || lower.contains("oldalon")
                || lower.contains("visszaváltási")
                || lower.contains("húspult")
                || lower.contains("vásárlásától")
                || lower.contains("kuponos")
                || lower.matches("(?iu)^(?:akár\\s+)?\\d+\\s*mosás(?:ra|hoz|nak|ig)?$")
                || lower.contains("vigyél vissza")
                || lower.contains("db-tól")
                || lower.contains("db-től")
                || lower.contains("cs.-tól")
                || lower.contains("esetén")
                || lower.contains("nem tartalmazza")
                || lower.contains("feltüntetett")
                || lower.contains("visszaváltás")
                || lower.contains("töltsd le")
                || lower.contains("spórolás")
                || lower.contains("kupon")
                || lower.contains("tesco.hu")
                || lower.contains("auchan.hu")
                || lower.contains("nagybevásárlás")
                || lower.contains("váltható")
                || lower.contains("ruházható")
                || lower.contains("olcsóbb")
                || lower.contains("mostantól")
                || lower.contains("vigyél vissza")
                || lower.contains("ai által")
                || lower.contains("válogatva itthonról")
                || lower.matches("(?iu)^(?:.*pultban\\s+)?kapható\\.?$");
    }

    private static boolean looksLikeProductName(String name) {
        return !isWeakProductName(name) && (name.matches(".*\\p{L}{3,}.*") || name.matches("[A-Z]{2}"));
    }

    private static String cleanProductName(String name) {
        return cleanProductName(name, 8);
    }

    private static String cleanProductName(String name, int maxWords) {
        if (name == null || name.isBlank()) {
            return "";
        }
        String cleaned = name;
        cleaned = cleaned.replaceAll("(?iu)^azon melegében\\s*", " ");
        cleaned = cleaned.replaceAll("(?iu)^el[oö]sz[oö]r(?:\\s+nálunk!?)?\\s*", " ");
        cleaned = cleaned.replaceAll("(?iu)^kiszerelésben\\s*", " ");
        cleaned = cleaned.replaceAll("(?iu)^\\d+\\s*(?:liter|l)\\s+", " ");
        cleaned = DISCLAIMER.matcher(cleaned).replaceAll(" ");
        cleaned = cleaned.replaceAll("(?i)\\b\\d{5,8}\\b", " ");
        cleaned = cleaned.replaceAll("(?iu)(?:^|\\s)(?:csak|akció%?|szuper\\s*ár!?)(?=\\s|$)", " ");
        cleaned = cleaned.replaceAll("(?iu)\\d{1,2}[,.]\\d{1,2}\\s*%", " ");
        cleaned = cleaned.replaceAll("[-+]?\\d{1,3}\\s*%", " ");
        cleaned = cleaned.replaceAll("(?iu)\\d{1,2}\\.\\d{1,2}\\.?", " ");
        cleaned = cleaned.replaceAll(
                "(?iu)\\b(?:csütörtök\\p{L}*|szerdáig|vasárnapig|hétfő\\p{L}*|kedd\\p{L}*)\\b", " ");
        cleaned = WEIGHT_TOKEN.matcher(cleaned).replaceAll(" ");
        cleaned = cleaned.replaceAll("(?iu)\\s+\\d+[\\d.,]*\\s*(?:g|kg|dkg|ml|cl|dl|l)\\b", " ");
        cleaned = cleaned.replaceAll("^[\\s,.;:%/-]+", "").replaceAll("[\\s,.;:/-]+$", "");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        String[] words = cleaned.split("\\s+");
        if (maxWords > 0 && words.length > maxWords) {
            cleaned = String.join(" ", java.util.Arrays.copyOfRange(words, words.length - maxWords, words.length));
        }
        return cleaned;
    }

    private static boolean isDescriptionFragment(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("azon melegében")
                || (lower.startsWith("azon melegében") && wordCount(name) <= 2)
                || lower.startsWith("csont nélkül")
                || lower.contains("kiszolgálópult")
                || lower.contains("kiszerelésben is")
                || lower.equals("kiszerelésben")
                || lower.contains("spórolás")
                || lower.contains("töltsd le")
                || lower.contains("appot")
                || lower.contains("pici ár")
                || lower.contains("reklámújság")
                || lower.contains("töltőtömeg")
                || lower.startsWith("gyorsfagyasztott")
                || lower.startsWith("hámozott")
                || lower.endsWith("(")
                || lower.matches("(?iu)^\\d+\\s*(?:liter|l)\\b.*")
                || isDateLeadIn(lower);
    }

    public static String tidyProductName(String raw) {
        return tidyProductName(raw, 8);
    }

    public static String tidyProductName(String raw, int maxWords) {
        return cleanProductName(raw, maxWords);
    }

    public static boolean isJunkProductName(String name) {
        return name == null || name.isBlank() || isSkippableLine(name) || !looksLikeProductName(name)
                || isDescriptionFragment(name) || isWeakProductName(name) || isSloganName(name);
    }

    public static boolean isWeakProductName(String name) {
        if (name == null) {
            return true;
        }
        String trimmed = name.replaceAll("\\s+", " ").trim();
        if ((trimmed.length() < 3 && !trimmed.matches("[A-Z]{2}")) || trimmed.contains("http")
                || trimmed.toLowerCase(Locale.ROOT).contains("www.")) {
            return true;
        }
        if (trimmed.startsWith("%")) {
            return true;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (isDisclaimerLine(lower)
                || lower.matches("(?iu)^(csomag|darab|doboz|db|db[- ]*t[oóöő]l|csak|akció)$")
                || lower.matches("(?iu)^\\d+\\s*(?:db|cs\\.?|darab|csomag)[- .]*t[oóöő]l$")
                || lower.matches("(?iu)^(aldi|penny|tesco|spar|interspar|auchan|metro|real|reál|cba)$")
                || lower.contains("darab/készlet")
                || lower.contains("doboz díj")
                || lower.equals("díj")
                || lower.endsWith(" díj")
                || lower.contains("db/cs")
                || lower.startsWith("frissen sütve")
                || lower.startsWith("ft/")
                || lower.matches("(?iu)^(?:\\d+\\s+)?(?:napig|hétig|óráig)$")
                || lower.contains("kereskedő")
                || isSloganName(trimmed)
                || isDescriptionFragment(trimmed)) {
            return true;
        }
        if (trimmed.matches("[A-Z]{2}")) {
            return false;
        }
        return lower.matches("^[\\d ./%gkgmlcsdbáéíóöőúüű-]+$");
    }

    public static boolean isSloganName(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("mostantól")
                || lower.contains("még több akció")
                || lower.contains("először")
                || lower.contains("olcsóbb")
                || lower.contains("szuper ár")
                || lower.contains("válogatva")
                || lower.contains("jégkrém-kiárusítás")
                || lower.contains("jégkrém kiárusítás")
                || lower.startsWith("akár")
                || lower.contains("pici ár")
                || lower.contains("töltsd")
                || lower.contains("appot")
                || lower.matches("(?iu)^ft[/ ].*")
                || lower.equals("bbq")
                || lower.contains("nagybevásárlás")
                || lower.contains("kedvezmény")
                || lower.contains("ingyen");
    }

    public static List<ParsedProduct> keepPresentableProducts(List<ParsedProduct> products) {
        if (products == null || products.isEmpty()) {
            return List.of();
        }
        List<ParsedProduct> kept = new ArrayList<>();
        for (ParsedProduct product : products) {
            if (product == null || isWeakProductName(product.name()) || isSloganName(product.name())) {
                continue;
            }
            kept.add(product);
        }
        return kept;
    }

    private static boolean shouldJoinWithSpace(String left, String right, float gap) {
        if (gap > 1.5f) {
            return true;
        }
        if (left == null || right == null || left.isBlank() || right.isBlank()) {
            return false;
        }
        char last = left.charAt(left.length() - 1);
        char first = right.charAt(0);
        return left.length() >= 2 && right.length() >= 2
                && Character.isLetter(last) && Character.isLetter(first);
    }

    private static boolean isPennyLandingPage(String url) {
        String lower = url.toLowerCase();
        return lower.contains("penny.hu") && !lower.contains(".pdf") && !lower.contains("publitas");
    }

    private void addPennyViewer(Map<String, DiscoveredPaper> papers, String url, LocalDate today) {
        if (!FlyerUrlPolicy.isAllowed(url) || isPennyLandingPage(url) || isPennyReweUrl(url)) {
            return;
        }
        papers.putIfAbsent(url, new DiscoveredPaper(
                "penny",
                "PENNY reklámújság",
                url,
                url.toLowerCase().contains(".pdf") ? url : null,
                "penny:" + url,
                today.minusDays(3),
                today.plusDays(4)
        ));
    }
}
