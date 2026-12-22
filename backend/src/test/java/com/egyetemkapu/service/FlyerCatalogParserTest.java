package com.egyetemkapu.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlyerCatalogParserTest {

    private final FlyerCatalogParser parser = new FlyerCatalogParser();
    private final LocalDate today = LocalDate.of(2026, 9, 6);

    @Test
    void skipsExpiredAldiPublications() {
        String html = """
                <a href="https://szorolap.aldi.hu/aldi_online_akcios_ujsag_2026_05_14_kw20_x/">old</a>
                <a href="https://szorolap.aldi.hu/aldi_online_akcios_ujsag_2026_kw36/">last</a>
                <a href="https://szorolap.aldi.hu/aldi_kozepso_sor_termekei_37_het/">now</a>
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverAldiPublications(html, LocalDate.of(2026, 9, 10));
        assertEquals(1, papers.size());
        assertTrue(papers.getFirst().sourceKey().contains("37"));
        assertEquals(LocalDate.of(2026, 9, 10), papers.getFirst().validFrom());
        assertEquals(LocalDate.of(2026, 9, 16), papers.getFirst().validTo());
    }

    @Test
    void discoversAldiViewerLinks() {
        String html = "<a href=\"https://szorolap.aldi.hu/aldi_online_akcios_ujsag_2026_kw36/\">újság</a>";
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverAldiPublications(html, today);
        assertEquals(1, papers.size());
        assertEquals("aldi:aldi_online_akcios_ujsag_2026_kw36", papers.getFirst().sourceKey());
        assertTrue(papers.getFirst().officialUrl().contains("szorolap.aldi.hu"));
    }

    @Test
    void fallsBackToCurrentIsoWeekWhenAldiHtmlHasNoLinks() {
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverAldiPublications("<html></html>", today);
        assertFalse(papers.isEmpty());
        assertTrue(papers.getFirst().sourceKey().contains("kw"));
    }

    @Test
    void discoversSparPdfsAndSkipsStoreOpenings() {
        String html = """
                <a href="https://www.spar.hu/content/dam/sparhuwebsite/_flyers/2026/0903/spar-szorolap-0903p.pdf">SPAR</a>
                <a href="https://www.spar.hu/content/dam/sparhuwebsite/_flyers/2026/0903/spar-partner-nyitas.pdf">nyitás</a>
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverSparPdfs(html, today);
        assertTrue(papers.stream().anyMatch(paper ->
                paper.officialUrl().contains("/ajanlatok/spar/260903-1-spar-szorolap")
                        && paper.pdfUrl().contains("spar-szorolap-0903p.pdf")));
        assertTrue(papers.stream().noneMatch(paper -> paper.pdfUrl() != null && paper.pdfUrl().contains("nyitas")));
    }

    @Test
    void discoversSparCataloguePagesFromListingHtml() {
        String html = """
                <a href="https://www.spar.hu/ajanlatok/spar/260903-1-spar-szorolap">SPAR</a>
                <a href="https://www.spar.hu/ajanlatok/interspar/260903-2-interspar-szorolap">INTERSPAR</a>
                <a href="/ajanlatok/spar-market/260903-3-spar-market-city-spar">Market</a>
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverSparPdfs(html, today);
        assertTrue(papers.stream().anyMatch(paper ->
                "https://www.spar.hu/ajanlatok/spar/260903-1-spar-szorolap".equals(paper.officialUrl())));
        assertTrue(papers.stream().anyMatch(paper ->
                "https://www.spar.hu/ajanlatok/interspar/260903-2-interspar-szorolap".equals(paper.officialUrl())));
        assertTrue(papers.stream().anyMatch(paper ->
                "https://www.spar.hu/ajanlatok/spar-market/260903-3-spar-market-city-spar".equals(paper.officialUrl())));
    }

    @Test
    void fallsBackToWeeklySparDamPathsWhenHtmlHasNoPdfs() {
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverSparPdfs("<html></html>", today);
        assertFalse(papers.isEmpty());
        assertTrue(papers.stream().anyMatch(paper -> paper.pdfUrl().contains("spar-szorolap-0903p.pdf")));
        assertTrue(papers.stream().anyMatch(paper ->
                paper.officialUrl().contains("/ajanlatok/spar/260903-1-spar-szorolap")));
    }

    @Test
    void skipsStoreSpecificSparCataloguesAndUsesWeeklyPdfNames() {
        LocalDate thursday = LocalDate.of(2026, 9, 10);
        String html = """
                <a href="https://www.spar.hu/ajanlatok/spar/260910-4-spar-paks-uzlet-megujulas">paks</a>
                <a href="https://www.spar.hu/ajanlatok/spar-market/260910-5-spar-market-torokbalint-szorolap">tórok</a>
                <a href="https://www.spar.hu/ajanlatok/spar/260910-1-spar-szorolap">SPAR</a>
                <a href="https://www.spar.hu/ajanlatok/interspar/260910-2-interspar-szorolap">INTERSPAR</a>
                <a href="https://www.spar.hu/ajanlatok/spar-market/260910-3-spar-market-city-spar">Market</a>
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverSparPdfs(html, thursday);
        assertTrue(papers.stream().noneMatch(paper -> paper.officialUrl().contains("paks")));
        assertTrue(papers.stream().noneMatch(paper -> paper.officialUrl().contains("torokbalint")));
        assertTrue(papers.stream().anyMatch(paper ->
                paper.officialUrl().contains("/ajanlatok/spar/260910-1-spar-szorolap")
                        && paper.pdfUrl().contains("spar-szorolap-0910p.pdf")));
        assertTrue(papers.stream().anyMatch(paper ->
                paper.officialUrl().contains("/ajanlatok/interspar/260910-2-interspar-szorolap")
                        && paper.pdfUrl().contains("interspar-szorolap0910p.pdf")));
        assertTrue(papers.stream().anyMatch(paper ->
                paper.officialUrl().contains("/ajanlatok/spar-market/260910-3-spar-market-city-spar")
                        && paper.pdfUrl().contains("spar-market-cityspar0910.pdf")));
    }

    @Test
    void acceptsPreviewSparSlugsAndPrefersListedPdfNames() {
        LocalDate saturday = LocalDate.of(2026, 9, 12);
        String html = """
                <a href="https://www.spar.hu/ajanlatok/spar/260912-1-spar-szorolap-p">preview</a>
                <a href="https://www.spar.hu/content/dam/sparhuwebsite/_flyers/2026/0910/spar-szorolap0910p.pdf">pdf</a>
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverSparPdfs(html, saturday);
        assertTrue(papers.stream().anyMatch(paper -> "spar:spar:2026-09-12".equals(paper.sourceKey())));
        assertTrue(papers.stream().anyMatch(paper ->
                "spar:spar:2026-09-10".equals(paper.sourceKey())
                        && paper.pdfUrl().contains("spar-szorolap0910p.pdf")));
    }

    @Test
    void keepsTheSuffixedPennyLeafletFolderFromTheSite() {
        String html = """
                <a href="https://files.rewe.co.at/PennyIntLeaflet/HU/202651184233/?utm_source=penny">51</a>
                <a href="https:\\/\\/files.rewe.co.at\\/PennyIntLeaflet\\/HU\\/2026525337620\\/">52</a>
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverPennyPapers(html, LocalDate.of(2026, 12, 22));
        assertTrue(papers.stream().anyMatch(paper ->
                "https://files.rewe.co.at/PennyIntLeaflet/HU/202651184233/".equals(paper.officialUrl())
                        && LocalDate.of(2026, 12, 17).equals(paper.validFrom())
                        && LocalDate.of(2026, 12, 23).equals(paper.validTo())));
        assertTrue(papers.stream().anyMatch(paper ->
                "https://files.rewe.co.at/PennyIntLeaflet/HU/2026525337620/".equals(paper.officialUrl())));
        assertTrue(papers.stream().noneMatch(paper ->
                "https://files.rewe.co.at/PennyIntLeaflet/HU/202651/".equals(paper.officialUrl())
                        || "https://files.rewe.co.at/PennyIntLeaflet/HU/202652/".equals(paper.officialUrl())));
    }

    @Test
    void pennyLeafletSpanningTwoWeeksStaysValidThroughTheLaterWeek() {
        FlyerCatalogParser.DiscoveredPaper paper = parser.discoverPennyPapers(
                "<a href=\"https://files.rewe.co.at/PennyIntLeaflet/HU/2026525337620/\">52</a>",
                LocalDate.of(2026, 12, 22)).stream()
                .filter(item -> "penny:rewe:202652".equals(item.sourceKey()))
                .findFirst()
                .orElseThrow();
        String html = """
                <html><head><title>PENNY 52-53. heti rekl&#225;m&#250;js&#225;g</title></head>
                <body><div id="text-container"><p>TEJ 199 Ft</p></div></body></html>
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parsePennyLeaflet(paper, html);
        assertEquals(LocalDate.of(2026, 12, 24), catalog.paper().validFrom());
        assertEquals(LocalDate.of(2027, 1, 6), catalog.paper().validTo());
    }

    @Test
    void fallsBackToReweWeeklyLeafletAndSkipsLandingPages() {
        String html = "<a href=\"https://www.penny.hu/reklamujsag\">újság</a>";
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverPennyPapers(html, today);
        assertTrue(papers.stream().noneMatch(paper -> paper.officialUrl().contains("penny.hu")));
        FlyerCatalogParser.DiscoveredPaper week36 = papers.stream()
                .filter(paper -> "penny:rewe:202636".equals(paper.sourceKey()))
                .findFirst()
                .orElseThrow();
        assertEquals("https://files.rewe.co.at/PennyIntLeaflet/HU/202636/", week36.officialUrl());
        assertEquals(LocalDate.of(2026, 9, 3), week36.validFrom());
        assertEquals(LocalDate.of(2026, 9, 9), week36.validTo());
    }

    @Test
    void parsesPennyFlippingBookPagesAndOcr() {
        FlyerCatalogParser.DiscoveredPaper paper = parser.pennyWeeklyFallbacks(today).stream()
                .filter(item -> "penny:rewe:202636".equals(item.sourceKey()))
                .findFirst()
                .orElseThrow();
        String html = """
                <html><head><title>PENNY 36. heti rekl&#225;m&#250;js&#225;g</title></head>
                <body>
                <a class="internalLink" rel="next" href="./2/" title="kedvezmeny">2</a>
                <a class="internalLink" rel="last" href="./36-37/" title="juttatasok">36-37</a>
                <div id="text-container" itemprop="text">
                  <h1>PENNY 36. heti rekl&#225;m&#250;js&#225;g</h1>
                  <p>Kakaós csiga 249 Ft Made with FlippingBook</p>
                </div>
                </body></html>
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parsePennyLeaflet(paper, html);
        assertEquals("PENNY 36. heti reklámújság", catalog.paper().title());
        assertEquals(36, catalog.pages().size());
        assertTrue(catalog.pages().getFirst().imageUrl().endsWith("page0001_5.jpg"));
        assertEquals("2/", parser.pennyPageRelPath(html, 2));
        assertEquals("36-37/", parser.pennyPageRelPath(html, 36));
        assertTrue(catalog.products().stream().anyMatch(product -> product.name().toLowerCase().contains("csiga")));
    }

    @Test
    void splitsPennyLeafletIntoPageParagraphs() {
        String html = """
                <div id="text-container"><p>SISSY TEJ 225 Ft az első oldalon</p>
                <p>FOKHAGYMA 599 Ft a második oldalon</p></div>
                """;
        List<String> pages = parser.extractPennyParagraphs(html);
        assertEquals(2, pages.size());
        assertTrue(pages.getFirst().contains("SISSY"));
        assertTrue(pages.get(1).contains("FOKHAGYMA"));
        String withMarker = """
                <div id="text-container"><p>MANDARIN I. osztály</p>
                <p>penny.hu 2</p>
                <p>KALIFORNIAI PAPRIKA I. osztály</p></div>
                """;
        List<String> aligned = parser.extractPennyParagraphs(withMarker);
        assertEquals(3, aligned.size());
        assertEquals("penny.hu 2", aligned.get(1));
        assertFalse(parser.extractPennyPageText(html).contains("FOKHAGYMA"));
    }

    @Test
    void extractsProductNamesFromPlainText() {
        List<FlyerCatalogParser.ParsedProduct> products = parser.extractProductNames("Kakaós csiga 249 Ft tej 199 Ft", 1);
        assertTrue(products.stream().anyMatch(product -> product.name().toLowerCase().contains("csiga")));
        assertTrue(products.stream().anyMatch(product -> product.name().equalsIgnoreCase("tej")));
    }

    @Test
    void extractsAldiStyleProductNamesAndDropsUnits() {
        String text = """
                GOURMET
                TÚRÓS TÁSKA PESTO
                95 g/darab
                1 105,26 Ft/kg
                HÚSMESTER FRISS DARÁLT SERTÉSHÚS
                1 299 Ft/kg
                """;
        List<FlyerCatalogParser.ParsedProduct> products = parser.extractProductNames(text, 1);
        assertTrue(products.stream().anyMatch(product -> product.name().toUpperCase().contains("TÚRÓS TÁSKA")));
        assertTrue(products.stream().anyMatch(product -> product.name().toUpperCase().contains("DARÁLT SERTÉSHÚS")));
        assertTrue(products.stream().noneMatch(product -> product.name().equalsIgnoreCase("darab")));
    }

    @Test
    void mapsPennySubstrateUrlToTextOverlay() {
        String image = "https://files.rewe.co.at/PennyIntLeaflet/HU/202636/files/assets/common/page-html5-substrates/page0002_2.jpg";
        assertEquals(
                "https://files.rewe.co.at/PennyIntLeaflet/HU/202636/files/assets/common/page-textlayers/page0002_1.png",
                FlyerCatalogParser.pennyTextLayerUrl(image));
        assertNull(FlyerCatalogParser.pennyTextLayerUrl("https://www.spar.hu/x.pdf"));
        assertTrue(FlyerCatalogParser.sharperPennyPhoto(image).endsWith("page0002_5.jpg"));
        assertTrue(FlyerCatalogParser.pennyPhotoCandidates(
                image.replace("page0002_2.jpg", "page0003_5.jpg")).contains(
                image.replace("page0002_2.jpg", "page0003_2.jpg")));
    }

    @Test
    void parsesPublitasProductsAndPages() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "aldi", "Régi cím", "https://szorolap.aldi.hu/demo/", null, "aldi:demo", today, today);
        String data = """
                {"config":{"publicationTitle":"ALDI újság 2026.09.03-2026.09.09","downloadPdfUrl":"https://view.publitas.com/x.pdf"}}
                """;
        String spreads = """
                {"spreads":[{"pages":[{"number":2,"images":{"at800":"/resize/page.jpg"},"products":[{"title":"Kakaóscsiga","price":"249"}]}]}]}
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parsePublitas(paper, data, spreads);
        assertEquals("ALDI újság 2026.09.03-2026.09.09", catalog.paper().title());
        assertEquals("https://view.publitas.com/x.pdf", catalog.paper().pdfUrl());
        assertEquals(1, catalog.pages().size());
        assertEquals(2, catalog.pages().getFirst().pageNumber());
        assertEquals("https://szorolap.aldi.hu/resize/page.jpg", catalog.pages().getFirst().imageUrl());
        assertEquals("Kakaóscsiga", catalog.products().getFirst().name());
        assertEquals(LocalDate.of(2026, 9, 3), catalog.paper().validFrom());
    }

    @Test
    void extractsPublitasProductsFromPageOcrWhenHotspotsAreMissing() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "aldi", "ALDI", "https://szorolap.aldi.hu/demo/", null, "aldi:demo", today, today);
        String spreads = """
                [{"pages":[{"number":1,"images":{"at800":"/resize/page.jpg"},"text":"TÚRÓS TÁSKA 1 299 Ft/kg"}]}]
                """;
        FlyerCatalogParser.ParsedCatalog catalog = new com.egyetemkapu.service.flyer.GenericFlyerExtractor(parser)
                .fillProducts(parser.parsePublitas(paper, null, spreads));
        assertEquals(1, catalog.pages().size());
        assertFalse(catalog.products().isEmpty());
        assertTrue(catalog.products().getFirst().name().toUpperCase().contains("TÚRÓS"));
    }

    @Test
    void resolvesRelativeAndProtocolRelativeAssetUrls() {
        assertEquals(
                "https://szorolap.aldi.hu/resize/page.jpg",
                FlyerCatalogParser.resolveAssetUrl("https://szorolap.aldi.hu/aldi_kw36/", "/resize/page.jpg"));
        assertEquals(
                "https://view.publitas.com/page.jpg",
                FlyerCatalogParser.resolveAssetUrl("https://szorolap.aldi.hu/x/", "//view.publitas.com/page.jpg"));
        assertNull(FlyerCatalogParser.resolveAssetUrl("https://szorolap.aldi.hu/x/", "http://evil.example/x.jpg"));
        assertNull(FlyerCatalogParser.resolveAssetUrl("https://szorolap.aldi.hu/x/", "https://evil.example/x.jpg"));
        assertNull(FlyerCatalogParser.resolveAssetUrl("https://szorolap.aldi.hu/x/", "https://169.254.169.254/publitas/x.jpg"));
    }

    @Test
    void pennyDiscoveryKeepsAllowlistedViewersAndDropsPoisonedHosts() {
        String html = """
                <a href="https://169.254.169.254/publitas/stolen">no</a>
                <a href="https://evil.example/szorolap/stolen">no</a>
                <a href="http://view.publitas.com/penny/insecure">no</a>
                <a href="https://view.publitas.com/penny/ok">yes</a>
                """;
        java.util.List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverPennyPapers(html, today);
        assertTrue(papers.stream().anyMatch(paper ->
                "https://view.publitas.com/penny/ok".equals(paper.officialUrl())));
        assertTrue(papers.stream().noneMatch(paper ->
                paper.officialUrl().contains("169.254")
                        || paper.officialUrl().contains("evil.example")
                        || paper.officialUrl().startsWith("http://view.publitas.com")));
    }

    @Test
    void parsePublitasDropsOffAllowlistPdfDownloads() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "aldi", "ALDI", "https://szorolap.aldi.hu/demo/",
                "https://szorolap.aldi.hu/demo.pdf", "aldi:demo", today, today);
        String data = """
                {"config":{"publicationTitle":"ALDI","downloadPdfUrl":"https://evil.example/x.pdf"}}
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parsePublitas(paper, data, null);
        assertEquals("https://szorolap.aldi.hu/demo.pdf", catalog.paper().pdfUrl());
    }


    @Test
    void extractsHtmlProductsFromJsonLd() {
        String html = """
                <script type="application/ld+json">
                {"@type":"Product","name":"Kakaóscsiga","offers":{"price":"249"}}
                </script>
                """;
        List<FlyerCatalogParser.ParsedProduct> products = parser.extractHtmlProducts(html);
        assertEquals(1, products.size());
        assertEquals("Kakaóscsiga", products.getFirst().name());
    }

    @Test
    void parsesTescoGraphqlLeafletsAndOrdersPagesByJpegNumber() {
        String json = """
                {"data":{"leaflets":{"items":[
                  {"id":690,"slug":"tesco-ujsag-2026-09-10","promoP1Name":"SM","leafletUrl":"https://digitalcontent.api.tesco.com/v2/media/x/sm.pdf","country":"hu","validFrom":"2026-09-10T06:00:00.000Z","validTo":"2026-09-16T21:59:59.000Z","type":"SM","pages":[
                    {"pagePNG":"https://digitalcontent.api.tesco.com/v2/media/x/SM.2.jpeg"},
                    {"pagePNG":"https://digitalcontent.api.tesco.com/v2/media/x/SM.1.jpeg"}
                  ]},
                  {"id":652,"slug":"tesco-ujsag-2026-08-05","promoP1Name":"BTS","leafletUrl":"https://digitalcontent.api.tesco.com/v2/media/x/cat.pdf","country":"hu","validFrom":"2026-08-05T06:00:00.000Z","validTo":"2026-09-13T21:59:59.000Z","type":"CAT","pages":[
                    {"pagePNG":"https://digitalcontent.api.tesco.com/v2/media/x/CAT.1.jpeg"}
                  ]},
                  {"id":689,"slug":"tesco-ujsag-2026-09-10","promoP1Name":"HM","leafletUrl":"https://digitalcontent.api.tesco.com/v2/media/x/hm.pdf","country":"hu","validFrom":"2026-09-10T06:00:00.000Z","validTo":"2026-09-16T21:59:59.000Z","type":"HM","pages":[
                    {"pagePNG":"https://digitalcontent.api.tesco.com/v2/media/x/HM.1.jpeg"}
                  ]},
                  {"id":1,"slug":"old","type":"HM","validFrom":"2026-05-01T00:00:00.000Z","validTo":"2026-05-07T00:00:00.000Z","pages":[]}
                ]}}}
                """;
        List<FlyerCatalogParser.ParsedCatalog> catalogs = parser.parseTescoGraphql(json, LocalDate.of(2026, 9, 10));
        assertEquals(List.of("Tesco Hipermarket", "Tesco Szupermarket", "Tesco Katalógus"),
                catalogs.stream().map(catalog -> catalog.paper().title()).toList());
        FlyerCatalogParser.ParsedCatalog supermarket = catalogs.get(1);
        assertEquals(List.of(1, 2), supermarket.pages().stream().map(FlyerCatalogParser.ParsedPage::pageNumber).toList());
        assertTrue(supermarket.paper().officialUrl().contains("/szupermarket/tesco-ujsag-2026-09-10/1"));
        assertEquals("tesco:HM:2026-09-10", catalogs.getFirst().paper().sourceKey());
        assertEquals(27, FlyerCatalogParser.tescoPageNumber("https://x/file.27.jpeg", 1));
    }

    @Test
    void extractsCoverProductNamesAndDropsSlogans() {
        String text = """
                ÍNYENC GRILLKOLBÁSZ
                2 330 Ft/kg
                KARLSKRONE ALKOHOLMENTES SÖR
                119 Ft
                MOSTANTÓL MÉG TÖBB AKCIÓ!
                """;
        List<FlyerCatalogParser.ParsedProduct> products = parser.extractProductNames(text, 1);
        assertTrue(products.stream().anyMatch(product -> product.name().toUpperCase().contains("GRILLKOLBÁSZ")));
        assertTrue(products.stream().anyMatch(product -> product.name().toUpperCase().contains("KARLSKRONE")
                || product.name().toUpperCase().contains("ALKOHOLMENTES")));
        assertTrue(products.stream().noneMatch(product ->
                product.name().equalsIgnoreCase("csomag")
                        || product.name().toUpperCase().contains("MOSTANTÓL")));
    }

    @Test
    void extractsLayoutNamesAndSkipsPrices() {
        List<FlyerCatalogParser.TextRun> runs = List.of(
                new FlyerCatalogParser.TextRun(40, 40, 160, 12, "Jägermeister gyógynövénylikőr"),
                new FlyerCatalogParser.TextRun(40, 90, 60, 12, "4359 Ft"),
                new FlyerCatalogParser.TextRun(400, 40, 140, 12, "Friss magyar csirkecomb"),
                new FlyerCatalogParser.TextRun(400, 88, 70, 12, "759 Ft/kg"),
                new FlyerCatalogParser.TextRun(250, 390, 120, 12, "Először nálunk")
        );
        List<FlyerCatalogParser.ParsedProduct> products = parser.extractProductNamesFromLayout(runs, 1);
        assertTrue(products.stream().anyMatch(product -> product.name().toLowerCase().contains("jägermeister")));
        assertTrue(products.stream().anyMatch(product -> product.name().toLowerCase().contains("csirkecomb")));
        assertTrue(products.stream().noneMatch(product -> product.name().toLowerCase().contains("először")));
    }

    @Test
    void replacesStoredProductsWhenNamesDiffer() {
        List<FlyerCatalogParser.ParsedProduct> parsed = List.of(
                new FlyerCatalogParser.ParsedProduct("Madre pizza", 1, null));
        assertTrue(FlyerCatalogParser.shouldReplaceStoredProducts(List.of("Őszibarack"), parsed));
        assertFalse(FlyerCatalogParser.shouldReplaceStoredProducts(List.of("Madre pizza"), parsed));
    }

    @Test
    void parsesCurrentCoopRegionalLeafletsAndSkipsPlaceholderImages() {
        String html = """
                <div class="swiper-slide">
                    <a class="image" style="background-image: url('https://www.coop.hu/wp-content/uploads/2026/09/coop_nyirzem_szorolap_20260924-0930.jpg');"></a>
                    <h3 class="title">Coop regionális szórólap szeptember 4. hét - Nyírzem/Szabolcs Coop</h3>
                    <p class="desc">Érvényes:<br/>2026. szeptember 24. - 2026. szeptember 30.</p>
                </div>
                <div class="swiper-slide">
                    <a class="image" style="background-image: url('https://www.coop.hu/wp-content/uploads/2022/05/bianko_ujsag_2022maj.jpg');"></a>
                    <h3 class="title">Coop regionális szórólap szeptember 3-4. hét - Mini</h3>
                    <p class="desc">Érvényes:<br/>2026. szeptember 17. - 2026. szeptember 30.</p>
                </div>
                <div class="swiper-slide">
                    <a class="image" style="background-image: url('https://www.coop.hu/wp-content/uploads/2026/08/coop_alfold_szorolap_20260801-0807.jpg');"></a>
                    <h3 class="title">Coop regionális szórólap - Alföld</h3>
                    <p class="desc">Érvényes:<br/>2026. augusztus 1. - 2026. augusztus 7.</p>
                </div>
                """;

        List<FlyerCatalogParser.ParsedCatalog> catalogs = parser.parseCoopFlyers(html, LocalDate.of(2026, 9, 28));

        assertEquals(1, catalogs.size());
        FlyerCatalogParser.ParsedCatalog leaflet = catalogs.getFirst();
        assertEquals("coop:coop-nyirzem-szorolap-2026-szeptember-4-het", leaflet.paper().sourceKey());
        assertEquals("Coop regionális szórólap szeptember 4. hét - Nyírzem/Szabolcs Coop", leaflet.paper().title());
        assertEquals(LocalDate.of(2026, 9, 24), leaflet.paper().validFrom());
        assertEquals(LocalDate.of(2026, 9, 30), leaflet.paper().validTo());
        assertEquals(
                "https://katalogus.coop.hu/coop-nyirzem-szorolap-2026-szeptember-4-het/",
                leaflet.paper().officialUrl());
        assertTrue(leaflet.pages().isEmpty());
        assertTrue(leaflet.products().isEmpty());
    }

    @Test
    void coopCatalogSlugKeepsTheStoreVariant() {
        assertEquals(
                "coop-tisza-szorolap-2026-szeptember-4-het-abc-szuper",
                FlyerCatalogParser.coopCatalogSlug(
                        "tisza",
                        "Coop regionális szórólap szeptember 4. hét - Tisza - Abc-Szuper",
                        2026));
        assertEquals(
                "coop-hetforras-szorolap-2026-szeptember-3-4-het",
                FlyerCatalogParser.coopCatalogSlug(
                        "hetforras",
                        "Coop regionális szórólap szeptember 3-4. hét - Hétforrás",
                        2026));
    }

    @Test
    void discoversAuchanCatalogsFromHomepageLinksAndEscapedJson() {
        String html = """
                <a href="https://reklamujsag.auchan.hu/online-katalogusok/2026/tr37/2026-09-10-09-16-heti-hipermarket-ajanlataink/?page=6">hiper</a>
                "https:\\u002F\\u002Freklamujsag.auchan.hu\\u002Fonline-katalogusok\\u002F2026\\u002Ftr37\\u002F2026-09-10-09-16-heti-szupermarket-ajanlataink\\u002F"
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverAuchanPapers(html, LocalDate.of(2026, 9, 15));
        assertTrue(papers.stream().anyMatch(paper ->
                "auchan:2026-09-10-09-16-heti-hipermarket-ajanlataink".equals(paper.sourceKey())
                        && paper.pdfUrl() == null
                        && "Auchan Hipermarket".equals(paper.title())
                        && paper.officialUrl().endsWith("/2026-09-10-09-16-heti-hipermarket-ajanlataink/")));
        assertTrue(papers.stream().anyMatch(paper ->
                "auchan:2026-09-10-09-16-heti-szupermarket-ajanlataink".equals(paper.sourceKey())));
        assertTrue(papers.stream().noneMatch(paper ->
                paper.pdfUrl() != null && paper.pdfUrl().contains("pdf/download.pdf")));
    }

    @Test
    void parsesAuchanIpaperPageTextAndSignedPageImages() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "auchan",
                "Auchan Hipermarket",
                "https://reklamujsag.auchan.hu/online-katalogusok/2026/tr37/2026-09-10-09-16-heti-hipermarket-ajanlataink/",
                null,
                "auchan:2026-09-10-09-16-heti-hipermarket-ajanlataink",
                LocalDate.of(2026, 9, 10),
                LocalDate.of(2026, 9, 16));
        String html = """
                <script>window.staticSettings = {
                  "name":"2026-09-10-09-16-heti-hipermarket-ajanlataink",
                  "pages":[1,2],
                  "pageTexts":["CSIRKE ALSÓCOMB 785 Ft ÉDESBURGONYA 589 Ft","SEGAFREDO KÁVÉ 1799 Ft"]
                };</script>
                token=KfKqKt-DGjOax5VLrmnZk_NtKvNGy_io9hIGE_m0Hf0&token_path=%2fiPaper%2fPapers%2f0d13e120-58cb-4d20-bd32-6b5557475386%2fPages%2f&expires=1789580561
                https://cdn.ipaper.io/iPaper/Papers/0d13e120-58cb-4d20-bd32-6b5557475386/Enrichments/x.json
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parseAuchanIpaper(paper, html);
        assertEquals(2, catalog.pages().size());
        assertTrue(catalog.pages().getFirst().text().contains("CSIRKE"));
        assertTrue(catalog.pages().getFirst().imageUrl().contains("/Pages/1/Zoom.jpg"));
        assertTrue(catalog.pages().getFirst().imageUrl().contains("cdn.ipaper.io"));
        assertFalse(catalog.pages().getFirst().imageUrl().contains("token_ignore_params"));
        assertEquals("Auchan Hipermarket", catalog.paper().title());
    }

    @Test
    void parsesAuchanIpaperImagesThatRequireTokenIgnoreParams() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "auchan",
                "Auchan Hipermarket",
                "https://reklamujsag.auchan.hu/online-katalogusok/2026/tr44/2026-10-29-11-04-heti-hipermarket-ajanlataink/",
                null,
                "auchan:2026-10-29-11-04-heti-hipermarket-ajanlataink",
                LocalDate.of(2026, 10, 29),
                LocalDate.of(2026, 11, 4));
        String html = """
                <script>window.staticSettings = {
                  "name":"2026-10-29-11-04-heti-hipermarket-ajanlataink",
                  "pages":[1,2],
                  "pageTexts":["KACSACOMB 1299 Ft","KARFIOL 399 Ft"]
                };</script>
                "aws":{"url":"https://cdn.ipaper.io/iPaper/Papers/386e4f68-e89a-4f43-8ecd-613a25b9c020/","policy":"token=HS256-bxReWT8qooEUZBdaVOtPEgT4Weg_ZY9FBYM283acoro\\u0026token_ignore_params=true\\u0026token_path=%2fiPaper%2fPapers%2f386e4f68-e89a-4f43-8ecd-613a25b9c020%2fPages%2f\\u0026expires=1793888238"}
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parseAuchanIpaper(paper, html);
        String image = catalog.pages().getFirst().imageUrl();
        assertTrue(image.contains("/Pages/1/Zoom.jpg"));
        assertTrue(image.contains("token=HS256-bxReWT8qooEUZBdaVOtPEgT4Weg_ZY9FBYM283acoro"));
        assertTrue(image.contains("token_ignore_params=true"));
        assertTrue(image.contains("expires=1793888238"));
    }

    @Test
    void discoversNationalLidlLeafletsAndSkipsRegionalOnes() {
        String html = """
                <a href="https://www.lidl.hu/l/hu/ujsag/akcios-ujsag-41-het-2026/ar/0?lf=HHZ"
                   class="flyer" id="flyer-01a0fcf6-ff2f-7a6f-8cb3-4f8efa06be61">
                    <span class="flyer__title">Akciós újság – 41. hét</span>
                </a>
                <a href="https://www.lidl.hu/l/hu/ujsag/regionalis-akciok-debrecen-42het/ar/0?lf=HHZ"
                   class="flyer" id="flyer-01a120bd-0f8e-7317-95ed-0165b776d176">
                    <span class="flyer__title">Regionális akciók – Debrecen</span>
                </a>
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverLidlPapers(html);
        assertEquals(1, papers.size());
        assertEquals("lidl:01a0fcf6-ff2f-7a6f-8cb3-4f8efa06be61", papers.getFirst().sourceKey());
        assertEquals("Akciós újság – 41. hét", papers.getFirst().title());
        assertEquals(
                "https://endpoints.leaflets.schwarz/v4/flyer?flyer_identifier=01a0fcf6-ff2f-7a6f-8cb3-4f8efa06be61",
                FlyerCatalogParser.lidlFlyerUrl(papers.getFirst().sourceKey()));
    }

    @Test
    void parsesLidlFlyerPagesImagesAndOfferDates() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "lidl",
                "Akciós újság – 41. hét",
                "https://www.lidl.hu/l/hu/ujsag/akcios-ujsag-41-het-2026/ar/0",
                null,
                "lidl:01a0fcf6-ff2f-7a6f-8cb3-4f8efa06be61",
                null,
                null);
        String json = """
                {"flyer":{
                  "title":"Akciós újság – 41. hét",
                  "pdfUrl":"https://assets.leaflets.schwarz/leaflets/pdfs/x.pdf",
                  "flyerUrlAbsolute":"https://www.lidl.hu/l/hu/ujsag/akcios-ujsag-41-het-2026/ar/0?lf=HHZ",
                  "offerStartDate":"2026-10-08",
                  "offerEndDate":"2026-10-14",
                  "pages":[
                    {"number":2,"image":"https://imgproxy.leaflets.schwarz/page-2.jpg","keyWords":"Danone Oikos"},
                    {"number":1,"image":"https://imgproxy.leaflets.schwarz/page-1.jpg","keyWords":"Milbona Joghurt"}
                  ]
                }}
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parseLidlFlyer(paper, json);
        assertEquals("Akciós újság – 41. hét", catalog.paper().title());
        assertEquals("https://www.lidl.hu/l/hu/ujsag/akcios-ujsag-41-het-2026/ar/0", catalog.paper().officialUrl());
        assertEquals("https://assets.leaflets.schwarz/leaflets/pdfs/x.pdf", catalog.paper().pdfUrl());
        assertEquals(LocalDate.of(2026, 10, 8), catalog.paper().validFrom());
        assertEquals(LocalDate.of(2026, 10, 14), catalog.paper().validTo());
        assertEquals(List.of(1, 2), catalog.pages().stream().map(FlyerCatalogParser.ParsedPage::pageNumber).toList());
        assertEquals("https://imgproxy.leaflets.schwarz/page-1.jpg", catalog.pages().getFirst().imageUrl());
        assertTrue(catalog.pages().getFirst().text().contains("Milbona"));
    }

    @Test
    void discoversRossmannMagazinesFromTheList() {
        String json = """
                [
                  {"id":333,"category_slug":"altalanos","label":"10.12 - 10.18."},
                  {"id":334,"category_slug":"baba"},
                  {"id":0,"category_slug":"../evil"}
                ]
                """;
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverRossmannPapers(json);
        assertEquals(2, papers.size());
        assertEquals("rossmann:333", papers.getFirst().sourceKey());
        assertEquals("Rossmann magazin", papers.getFirst().title());
        assertEquals("https://shop.rossmann.hu/magazin/altalanos/333", papers.getFirst().officialUrl());
        assertEquals(
                "https://magazin.microservices.rossmann.hu/storage/json/altalanos/333.json",
                FlyerCatalogParser.rossmannMagazineJsonUrl(papers.getFirst().officialUrl()));
        assertEquals("Rossmann baba", papers.get(1).title());
    }

    @Test
    void parsesRossmannPagesAndProductsFromTheMagazineJson() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "rossmann",
                "Rossmann magazin",
                "https://shop.rossmann.hu/magazin/altalanos/333",
                null,
                "rossmann:333",
                null,
                null);
        String json = """
                {
                  "name":"10.12 - 10.18.",
                  "valid_from":"2026-10-12",
                  "valid_to":"2026-10-18",
                  "pdf":"https://storage.googleapis.com/magazin-prod/333/secret.pdf",
                  "pages":{
                    "2":[
                      {"zoom":0,"page":2,"filePath":"https://assets.microservices.rossmann.hu/magazin-prod/333/333-2-0.webp"},
                      {"zoom":2,"page":2,"filePath":"https://assets.microservices.rossmann.hu/magazin-prod/333/333-2-2.webp"}
                    ],
                    "1":[
                      {"zoom":1,"page":1,"filePath":"https://assets.microservices.rossmann.hu/magazin-prod/333/333-1-1.webp"},
                      {"zoom":4,"page":1,"filePath":"https://evil.example/page.webp"},
                      {"zoom":3,"page":1,"filePath":"https://assets.microservices.rossmann.hu/magazin-prod/333/333-1-3.webp"}
                    ]
                  },
                  "pois":{
                    "1":[
                      {"page":1,"product":{"name":"Winston állateledel macskáknak - 100 g"}},
                      {"page":1,"product":{"name":"Winston állateledel macskáknak - 100 g"}},
                      {"page":1,"product":{"name":"Vibovit BY EUROVIT Dino Gyümölcsös Ízű Gumivitamin - 50 db"}},
                      {"page":1,"text":"108958"}
                    ]
                  }
                }
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parseRossmannMagazine(paper, json);
        assertEquals(LocalDate.of(2026, 10, 12), catalog.paper().validFrom());
        assertEquals(LocalDate.of(2026, 10, 18), catalog.paper().validTo());
        assertNull(catalog.paper().pdfUrl());
        assertEquals(List.of(1, 2), catalog.pages().stream().map(FlyerCatalogParser.ParsedPage::pageNumber).toList());
        assertEquals(
                "https://assets.microservices.rossmann.hu/magazin-prod/333/333-1-3.webp",
                catalog.pages().getFirst().imageUrl());
        assertEquals(List.of(
                "Vibovit Dino Gumivitamin",
                "Winston állateledel macskáknak - 100 g"),
                catalog.products().stream().map(FlyerCatalogParser.ParsedProduct::name).toList());
        assertEquals(1, catalog.products().getFirst().pageNumber());
        assertTrue(catalog.pages().getFirst().text().contains("Winston"));
        assertEquals(
                "https://storage.googleapis.com/magazin-prod/333/secret.pdf",
                FlyerCatalogParser.rossmannMagazinePdfUrl(json));
        assertNull(FlyerCatalogParser.rossmannMagazinePdfUrl(
                "{\"pdf\":\"https://evil.example/magazin-prod/333/secret.pdf\"}"));
    }

    @Test
    void rossmannOfferDatesFollowThePrintedRange() {
        FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                "rossmann",
                "Rossmann nyitási akciók",
                "https://shop.rossmann.hu/magazin/nyitasi-akciok/332",
                null,
                "rossmann:332",
                null,
                null);
        String json = """
                {
                  "name":"10.19 - 10.30.",
                  "valid_from":"2026-10-12",
                  "valid_to":"2026-10-25",
                  "pages":{"1":[{"zoom":1,"page":1,"filePath":"https://assets.microservices.rossmann.hu/magazin-prod/332/332-1-1.webp"}]}
                }
                """;
        FlyerCatalogParser.ParsedCatalog catalog = parser.parseRossmannMagazine(paper, json);
        assertEquals(LocalDate.of(2026, 10, 19), catalog.paper().validFrom());
        assertEquals(LocalDate.of(2026, 10, 30), catalog.paper().validTo());
    }

    @Test
    void discoversDmExpresszFromTheMagazinePage() {
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverDmPapers("""
                {"linkTarget":"https://magazin.dm.hu/expressz_2026-10-15","text":"Magazin érvényessége: október 15 - október 28."}
                """);

        assertEquals(1, papers.size());
        assertEquals("dm expressz", papers.getFirst().title());
        assertEquals("dm:expressz_2026-10-15", papers.getFirst().sourceKey());
        assertEquals("https://magazin.dm.hu/expressz_2026-10-15/", papers.getFirst().officialUrl());
        assertEquals(LocalDate.of(2026, 10, 15), papers.getFirst().validFrom());
        assertEquals(LocalDate.of(2026, 10, 28), papers.getFirst().validTo());
    }

    @Test
    void dmHotspotNamesKeepTheBrandPrintedAboveThem() {
        List<FlyerCatalogParser.ParsedProduct> products = parser.dmProducts("""
                [
                  {"type":"externalLink","title":"Tovább a weboldalra"},
                  {"type":"product","products":[{"title":"Micellás víz, érzékeny bőrre"}]},
                  {"type":"product","products":[{"title":"Testápoló lactourea oleo"}]}
                ]
                """, 1, """
                GARNIER
                micellás víz
                érzékeny bőrre
                700 ml
                Lactovit
                Lactourea Oleo
                testápoló
                400 ml
                """);

        assertEquals(
                List.of("GARNIER Micellás víz, érzékeny bőrre", "Lactovit Testápoló lactourea oleo"),
                products.stream().map(FlyerCatalogParser.ParsedProduct::name).toList());
        assertEquals(1, products.getFirst().pageNumber());
    }

    @Test
    void dmHotspotNamesFollowTheOfferAboveThePriceInsteadOfTheFirstSharedWord() {
        String page = """
                LANGHAARMÄDCHEN
                adventi kalendárium
                Edényfogó
                ajándékcsomag
                karácsonyi mintával
                NIVEA MEN
                Time To Be Epic
                ajándékcsomag
                YOGI TEA
                Lelki harmónia
                teaválogatás
                ajándékcsomag
                NIVEA
                Time To Reset
                ajándékcsomag
                Vaseline
                Hya Gorgeous
                ajándékcsomag
                essence
                Juicy Bomb
                ajándékcsomag
                AXE
                Black
                ajándékcsomag
                """;
        List<FlyerCatalogParser.ParsedProduct> products = parser.dmProducts("""
                [
                  {"products":[{"title":"Ajándékcsomag férfiaknak, Time to be Epic","brand":"NIVEA MEN"}]},
                  {"products":[{"title":"Ajándékcsomag bőrápoláshoz, Time to Reset","brand":"NIVEA"}]},
                  {"products":[{"title":"Edényfogó szett karácsonyi mintával","brand":"AMO LA CASA"}]},
                  {"products":[{"title":"Adventi kalendárium, Merry Christmas","brand":"LANGHAARMÄDCHEN"}]},
                  {"products":[{"title":"Ajándékcsomag, Lelki harmónia","brand":"Yogi"}]},
                  {"products":[{"title":"Mini szájfény szett, Juicy Bomb","brand":"essence"}]},
                  {"products":[{"title":"Férfi ajándékcsomag, Black","brand":"AXE"}]}
                ]
                """, 3, page);

        assertEquals(List.of(
                "NIVEA MEN Ajándékcsomag férfiaknak, Time to be Epic",
                "NIVEA Ajándékcsomag bőrápoláshoz, Time to Reset",
                "Edényfogó szett karácsonyi mintával",
                "LANGHAARMÄDCHEN Adventi kalendárium, Merry Christmas",
                "YOGI TEA Ajándékcsomag, Lelki harmónia",
                "essence Mini szájfény szett, Juicy Bomb",
                "AXE Férfi ajándékcsomag, Black"),
                products.stream().map(FlyerCatalogParser.ParsedProduct::name).toList());
    }

    @Test
    void rossmannPdfUrlAcceptsEscapedSlashesAndWashCountsStayOnProductNames() {
        assertEquals(
                "https://storage.googleapis.com/magazin-prod/335/axufSVtpyTJBz1d1Urf3oipCmMVrPikiJHzVrJ8s.pdf",
                FlyerCatalogParser.rossmannMagazinePdfUrl(
                        "{\"pdf\":\"https:\\/\\/storage.googleapis.com\\/magazin-prod\\/335\\/axufSVtpyTJBz1d1Urf3oipCmMVrPikiJHzVrJ8s.pdf\"}"));
        assertFalse(FlyerCatalogParser.isWeakProductName(
                "Silan Fresh Sky öblítő koncentrátum 64 mosás - 1408 ml"));
        assertTrue(FlyerCatalogParser.isWeakProductName("60 mosás"));
    }

    @Test
    void discoversCurrentMetroCatalogsAndDropsExpiredOnes() {
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverMetroPapers("""
                {"items":[
                  {"slug":"regi-katalogus","name":"Régi katalógus","validFrom":"2026-09-01","validTo":"2026-09-15"},
                  {"slug":"mm2610_brands","name":"Márkák katalógus 2026/10","validFrom":"2026-10-16","validTo":"2026-10-31T23:55:00.000+01:00"},
                  {"slug":"not a slug","name":"Rossz"},
                  {"slug":"olasz-katalogus","name":"Olasz katalógus"}
                ]}
                """, LocalDate.of(2026, 10, 29));

        assertEquals(List.of("metro:mm2610_brands", "metro:olasz-katalogus"),
                papers.stream().map(FlyerCatalogParser.DiscoveredPaper::sourceKey).toList());
        assertEquals("Márkák katalógus 2026/10", papers.getFirst().title());
        assertEquals("https://katalogus.metro.hu/mm2610_brands/", papers.getFirst().officialUrl());
        assertEquals(LocalDate.of(2026, 10, 16), papers.getFirst().validFrom());
        assertEquals(LocalDate.of(2026, 10, 31), papers.getFirst().validTo());
    }

    @Test
    void metroPageTextKeepsTheBrandWithTheProductName() {
        List<FlyerCatalogParser.ParsedProduct> products = parser.metroProducts("""
                METRO.HU
                2026.
                OKTÓBER 16–31.
                DANONE
                DANETTE PUDING
                többféle
                4x90-125 g/gyűjtő
                839,-
                PICK
                TÉLISZALÁMI
                400 g/db
                MAGYAR
                tejföl 20%
                gyűjtő
                1 gyűjtő
                3 gyűjtő
                MAGYAR
                UHT tej 2,8%
                MAGYAR
                ESL tej 2,8%
                Válogasd össze kedvenc terméked íz
                """, 2);

        assertEquals(
                List.of(
                        "DANONE DANETTE PUDING",
                        "PICK TÉLISZALÁMI",
                        "MAGYAR tejföl",
                        "MAGYAR UHT tej",
                        "MAGYAR ESL tej"),
                products.stream().map(FlyerCatalogParser.ParsedProduct::name).toList());
        assertEquals(2, products.getFirst().pageNumber());
    }

    @Test
    void metroCheesePageJoinsNameLinesAndDropsTheGluedPrice() {
        List<String> names = parser.metroProducts("""
                Paysan Breton
                camembert sajt
                250 g/db
                Gran Moravia
                darabolt
                parmezán jellegű
                sajt
                200 g/db
                Niva
                márványsajt
                kb. 1,25 kg/db
                Belga
                vaj 82%
                Brazzale
                reszelt sajt mix
                1 kg/db
                3899,Natúr vagy füstölt
                tehéntejes
                gomolya sajt
                kb. 1,5 kg/db
                ALPRO
                kókuszgurt
                ALPRO
                szójagurt
                többféle
                LURPAK
                sótlan vaj
                A FINOM ÉTEL
                LURPAKOT ÉRDEMEL
                200 g/db
                LURPAK
                kenhető keverék készítmény
                ARLA
                Apetina
                feta sajt
                500 g/db
                DobD fel
                valami
                különlegessel!
                """, 2).stream().map(FlyerCatalogParser.ParsedProduct::name).toList();

        assertEquals(List.of(
                "Paysan Breton camembert sajt",
                "Gran Moravia darabolt parmezán jellegű sajt",
                "Niva márványsajt",
                "Belga vaj",
                "Brazzale reszelt sajt mix",
                "Natúr vagy füstölt tehéntejes gomolya sajt",
                "ALPRO kókuszgurt",
                "ALPRO szójagurt",
                "LURPAK sótlan vaj",
                "LURPAK kenhető keverék készítmény",
                "ARLA Apetina feta sajt"), names);
    }

    @Test
    void metroStackedHeadlineStaysOneProductAndDropsTheSlogan() {
        List<String> names = parser.metroProducts("""
                *
                METRO.HU
                11
                2026.
                NOVEMBER 2-30.

                HOZD KI A LEGTÖBBET
                VÁSÁRLÁSAIDBÓL!

                Keresd kiemelt termékeinket egész évben!

                NANNA
                TOPPING
                HABSPRAY

                MAJONÉZ

                5 kg/db

                250 ml/db

                1 db:

                485,-

                1 l: 1940,-

                1 kg: 660,-

                PÁPAI
                FÜSTÖLT-FŐTT TARJA
                SZELETELT

                3299,LINDOR
                CSOKOLÁDÉ DESSZERT

                többféle
                200 g/db

                kg
                """, 1).stream().map(FlyerCatalogParser.ParsedProduct::name).toList();

        assertEquals(List.of(
                "NANNA TOPPING HABSPRAY",
                "MAJONÉZ",
                "PÁPAI FÜSTÖLT-FŐTT TARJA SZELETELT",
                "LINDOR CSOKOLÁDÉ DESSZERT"), names);
    }

    @Test
    void discoversCurrentRealPdfsAndJoinsRegionsThatShareOneFile() {
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverRealPapers("""
                <h3 class="et_pb_toggle_title">Bevásárló hétvége - Pest megye</h3>
                <iframe src="https://heyzine.com/flip-book/cdf837b5da.html"></iframe>
                <a href="https://real.hu/wp-content/uploads/2026/10/JAV4-Alfi-oktober-28-31.-01.pdf" download="" class="promotion-pdf-download">Letöltöm</a>
                <h3>Bevásárló hétvége - Kelet Magyarország</h3>
                <a href="https://real.hu/wp-content/uploads/2026/10/JAV4-Alfi-oktober-28-31.-01.pdf" download="" class="promotion-pdf-download">Letöltöm</a>
                <h3>Bevásárló hétvége - Kisalföld</h3>
                <a href="https://real.hu/wp-content/uploads/2026/10/Kisalfold-oktober-28-31.-01.pdf" download="" class="promotion-pdf-download">Letöltöm</a>
                <h3>Régi hétvége</h3>
                <a href="https://real.hu/wp-content/uploads/2026/09/regi-oktober-01-04.pdf" download="" class="promotion-pdf-download">Letöltöm</a>
                <a href="https://real.hu/wp-content/uploads/2022/08/Uzletszabalyzat.pdf">Üzletszabályzat</a>
                """, LocalDate.of(2026, 10, 29));

        assertEquals(
                List.of("real:jav4-alfi-oktober-28-31-01", "real:kisalfold-oktober-28-31-01"),
                papers.stream().map(FlyerCatalogParser.DiscoveredPaper::sourceKey).toList());
        assertEquals("Bevásárló hétvége - Pest megye, Kelet Magyarország", papers.getFirst().title());
        assertEquals(LocalDate.of(2026, 10, 28), papers.getFirst().validFrom());
        assertEquals(LocalDate.of(2026, 10, 31), papers.getFirst().validTo());
        assertEquals(
                "https://real.hu/wp-content/uploads/2026/10/Kisalfold-oktober-28-31.-01.pdf",
                papers.get(1).pdfUrl());
    }

    @Test
    void discoversCbaPostersAndFeaturedProducts() {
        List<FlyerCatalogParser.DiscoveredPaper> posters = parser.discoverCbaPosters("""
                <a href="https://www.cba.hu/wp-content/uploads/2026/10/CBA-Prima_OP_oktober_Piros.jpg" data-elementor-lightbox-title="CBA-Prima_OP_oktober_Piros">
                <img src="https://www.cba.hu/wp-content/uploads/2026/10/CBA-Prima_OP_oktober_Piros-1024x484.jpg">
                <img src="https://www.cba.hu/wp-content/uploads/2026/09/CBA-Prima_OP_szeptember_Regi.jpg">
                """, LocalDate.of(2026, 10, 29));

        assertEquals(1, posters.size());
        assertEquals("CBA Príma Piros", posters.getFirst().title());
        assertEquals("cba:cba-prima-op-oktober-piros", posters.getFirst().sourceKey());
        assertEquals(LocalDate.of(2026, 10, 1), posters.getFirst().validFrom());
        assertEquals(LocalDate.of(2026, 10, 31), posters.getFirst().validTo());
        assertEquals(
                "https://www.cba.hu/wp-content/uploads/2026/10/CBA-Prima_OP_oktober_Piros.jpg",
                posters.getFirst().pdfUrl());

        FlyerCatalogParser.ParsedCatalog featured = parser.parseCbaFeatured("""
                <h3>Érvényes: 2026.10.05- 10.31.</h3>
                <img src="https://www.cba.hu/wp-content/uploads/2026/10/CBA-Piros-gepsonka.png" alt="CBA PIROS GÉPSONKA">
                <h2 class="woocommerce-loop-product__title">CBA PIROS GÉPSONKA</h2>
                """, LocalDate.of(2026, 10, 29));

        assertEquals("cba:kiemelt:2026-10-05", featured.paper().sourceKey());
        assertEquals(LocalDate.of(2026, 10, 5), featured.paper().validFrom());
        assertEquals(LocalDate.of(2026, 10, 31), featured.paper().validTo());
        assertEquals("CBA PIROS GÉPSONKA", featured.products().getFirst().name());
        assertEquals(
                "https://www.cba.hu/wp-content/uploads/2026/10/CBA-Piros-gepsonka.png",
                featured.pages().getFirst().imageUrl());
    }

    @Test
    void discoversTheCurrentMediaMarktCampaignAndItsProducts() {
        String image = "https://cms-images.mmst.eu/1h4udvs0ugq1/cover/kedvezmenyeso.jpg";
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverMediaMarktPapers("""
                <p>Érvényes: 2026.07.24. - 2026.10.31.</p>
                <a href="/hu/campaign/kedvezmenyeso"><h3>Kedvezményeső</h3></a>
                <img src="%s?q=88&amp;w=495">
                <p>Érvényes: 2026.09.01. - 2026.09.15.</p>
                <a href="/hu/campaign/regi-akcio"><h3>Régi akció</h3></a>
                <img src="https://cms-images.mmst.eu/1h4udvs0ugq1/cover/regi.jpg">
                """.formatted(image), LocalDate.of(2026, 10, 29));

        assertEquals(1, papers.size());
        assertEquals("Kedvezményeső", papers.getFirst().title());
        assertEquals("mediamarkt:kedvezmenyeso:2026-07-24", papers.getFirst().sourceKey());
        assertEquals(LocalDate.of(2026, 7, 24), papers.getFirst().validFrom());
        assertEquals(LocalDate.of(2026, 10, 31), papers.getFirst().validTo());
        assertEquals(image, papers.getFirst().pdfUrl());

        List<FlyerCatalogParser.ParsedProduct> products = parser.mediaMarktProducts("""
                {"productName":"PHILIPS EP3343\\u002F50 Series 3300 LatteGo"}
                {"productName":"PHILIPS EP3343\\u002F50 Series 3300 LatteGo"}
                """, 1);
        assertEquals(List.of("PHILIPS EP3343/50 Series 3300 LatteGo"),
                products.stream().map(FlyerCatalogParser.ParsedProduct::name).toList());
        assertEquals(1, products.getFirst().pageNumber());
        assertNull(products.getFirst().imageUrl());
    }

    @Test
    void mediaMarktProductsUseTheirOwnPhotosAsPages() {
        List<FlyerCatalogParser.ParsedProduct> products = parser.mediaMarktProducts("""
                CofrMediaAssetsFeature:Media:hu:1529778":{"productMainImage":{"link":"https:\\u002F\\u002Fassets.mmsrg.com\\u002Fisr\\u002F166325\\u002Fc1\\u002F-\\u002FASSET_MMS_1"}}
                "manufacturerName":"PHILIPS","productName":"PHILIPS 100PQS9001 4K UHD QLED"
                CofrMediaAssetsFeature:Media:hu:1487398":{"productMainImage":{"link":"https://assets.mmsrg.com/isr/166325/c1/-/ASSET_MMS_2?q=80"}}
                "id":"Media:hu:1487398","productName":"PHILIPS 55MLED920"
                {"productName":"Termék neve"}
                """, 1);

        assertEquals(2, products.size());
        assertEquals(1, products.get(0).pageNumber());
        assertEquals("https://assets.mmsrg.com/isr/166325/c1/-/ASSET_MMS_1", products.get(0).imageUrl());
        assertEquals(2, products.get(1).pageNumber());
        assertEquals("https://assets.mmsrg.com/isr/166325/c1/-/ASSET_MMS_2", products.get(1).imageUrl());
    }

    @Test
    void discoversRealPdfsWhenTheDownloadAttributeHasNoValue() {
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverRealPapers("""
                <h3>Országos újság</h3>
                <a href="https://real.hu/wp-content/uploads/2026/11/2026_orszagos_ujsag_november_S.pdf" download class="promotion-pdf-download">Letöltöm</a>
                <h3>Bevásárló hétvége - Alfi</h3>
                <a href="https://real.hu/wp-content/uploads/2026/11/JAV4-Alfi-november-04-08.-01.pdf" download class="promotion-pdf-download">Letöltöm</a>
                <h3>Pontgyűjtő</h3>
                <a href="https://real.hu/wp-content/uploads/2026/11/Alfi_RealPont1_11_2026_S.pdf" download class="promotion-pdf-download">Letöltöm</a>
                """, LocalDate.of(2026, 11, 4));

        assertEquals(3, papers.size());
        assertEquals(LocalDate.of(2026, 11, 1), papers.get(0).validFrom());
        assertEquals(LocalDate.of(2026, 11, 30), papers.get(0).validTo());
        assertEquals(LocalDate.of(2026, 11, 4), papers.get(1).validFrom());
        assertEquals(LocalDate.of(2026, 11, 8), papers.get(1).validTo());
        assertEquals(LocalDate.of(2026, 11, 1), papers.get(2).validFrom());
        assertEquals(LocalDate.of(2026, 11, 30), papers.get(2).validTo());
    }

    @Test
    void keepsTheNewestCbaPostersAfterTheirNamedMonthHasEnded() {
        List<FlyerCatalogParser.DiscoveredPaper> posters = parser.discoverCbaPosters("""
                <img src="https://www.cba.hu/wp-content/uploads/2026/10/CBA-Prima_OP_oktober_Piros.jpg">
                <img src="https://www.cba.hu/wp-content/uploads/2026/09/CBA-Prima_OP_szeptember_Regi.jpg">
                """, LocalDate.of(2026, 11, 4));

        assertEquals(1, posters.size());
        assertEquals("cba:cba-prima-op-oktober-piros", posters.getFirst().sourceKey());
        assertEquals(LocalDate.of(2026, 10, 1), posters.getFirst().validFrom());
        assertEquals(LocalDate.of(2026, 11, 30), posters.getFirst().validTo());
    }

    @Test
    void discoversMediaMarktPromoListTeasers() {
        String image = "https://cms-images.mmst.eu/1h4udvs0ugq1/cover/xiaomi.jpg";
        List<FlyerCatalogParser.DiscoveredPaper> papers = parser.discoverMediaMarktPapers("""
                <p class="mms-ui-fRqpoc">Érvényes: 2026.10.13. - 2026.11.13.</p>
                </div>
                <a class="mms-ui-cJiGkM" href="/hu/promo-list/xiaomi_porszivo_261013"><h3>Xiaomi porszívók</h3></a>
                <img src="%s?q=88&amp;w=495">
                """.formatted(image), LocalDate.of(2026, 11, 4));

        assertEquals(1, papers.size());
        assertEquals("Xiaomi porszívók", papers.getFirst().title());
        assertEquals("mediamarkt:xiaomi_porszivo_261013:2026-10-13", papers.getFirst().sourceKey());
        assertEquals("https://www.mediamarkt.hu/hu/promo-list/xiaomi_porszivo_261013", papers.getFirst().officialUrl());
        assertEquals(image, papers.getFirst().pdfUrl());
        assertEquals(LocalDate.of(2026, 11, 13), papers.getFirst().validTo());
    }
}
