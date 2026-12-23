package com.egyetemkapu.service;

import com.egyetemkapu.model.Flyer;
import com.egyetemkapu.model.FlyerPage;
import com.egyetemkapu.repository.FlyerPageRepository;
import com.egyetemkapu.repository.FlyerRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class FlyerPageProxyService {

    static final int THUMB_WIDTH = 320;
    static final int MAX_CACHE_ENTRIES = 4_096;
    static final long MAX_CACHE_BYTES = 256L * 1024 * 1024;
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] GIF_MAGIC = {0x47, 0x49, 0x46, 0x38};

    private record CachedImage(MediaType type, byte[] body) {
    }

    private final FlyerRepository flyerRepository;
    private final FlyerPageRepository flyerPageRepository;
    private final FlyerHttpClient httpClient;
    private final FlyerPdfExtractor pdfExtractor;
    private final FlyerCatalogParser parser;
    private final ConcurrentHashMap<String, CachedImage> imageCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<CachedImage>> inflight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, byte[]> pdfCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> spreadsImageCache = new ConcurrentHashMap<>();
    private final AtomicLong cacheBytes = new AtomicLong();
    private final FlyerImageDiskCache diskCache;

    public FlyerPageProxyService(
            FlyerRepository flyerRepository,
            FlyerPageRepository flyerPageRepository,
            FlyerHttpClient httpClient,
            FlyerPdfExtractor pdfExtractor,
            FlyerCatalogParser parser,
            @Value("${app.flyer-cache-dir:uploads/flyer-pages}") String cacheDir) {
        this.flyerRepository = flyerRepository;
        this.flyerPageRepository = flyerPageRepository;
        this.httpClient = httpClient;
        this.pdfExtractor = pdfExtractor;
        this.parser = parser;
        this.diskCache = new FlyerImageDiskCache(Path.of(cacheDir).toAbsolutePath().normalize());
    }

    @Transactional(readOnly = true)
    // --- Page image ---
    public ResponseEntity<byte[]> pageImage(Long flyerId, int pageNumber) {
        return pageImage(flyerId, pageNumber, null);
    }

    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> pageImage(Long flyerId, int pageNumber, Integer width) {
        CachedImage full = fullImage(flyerId, pageNumber);
        if (width == null || width != THUMB_WIDTH) {
            return respond(full);
        }
        String thumbKey = flyerId + ":" + pageNumber + ":w" + THUMB_WIDTH;
        CachedImage thumb = cachedImage(thumbKey, FlyerImageDiskCache.thumbName(flyerId, pageNumber));
        if (thumb == null) {
            byte[] jpeg = thumbnailJpeg(full.body(), THUMB_WIDTH);
            thumb = jpeg.length > 32 ? new CachedImage(MediaType.IMAGE_JPEG, jpeg) : full;
            storeImage(thumbKey, FlyerImageDiskCache.thumbName(flyerId, pageNumber), thumb);
        }
        return respond(thumb);
    }

    public void evictFlyer(Long flyerId) {
        if (flyerId == null) {
            return;
        }
        String prefix = flyerId + ":";
        imageCache.entrySet().removeIf(entry -> {
            if (!entry.getKey().startsWith(prefix)) {
                return false;
            }
            cacheBytes.addAndGet(-entry.getValue().body().length);
            return true;
        });
        diskCache.evictFlyer(flyerId);
    }

    private CachedImage fullImage(Long flyerId, int pageNumber) {
        String cacheKey = flyerId + ":" + pageNumber;
        CachedImage cached = cachedImage(cacheKey, FlyerImageDiskCache.fullName(flyerId, pageNumber));
        if (cached != null) {
            return cached;
        }
        CompletableFuture<CachedImage> created = new CompletableFuture<>();
        CompletableFuture<CachedImage> existing = inflight.putIfAbsent(cacheKey, created);
        if (existing != null) {
            try {
                return existing.join();
            } catch (CompletionException e) {
                if (e.getCause() instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw e;
            }
        }
        try {
            CachedImage raced = cachedImage(cacheKey, FlyerImageDiskCache.fullName(flyerId, pageNumber));
            if (raced != null) {
                created.complete(raced);
                return raced;
            }
            CachedImage image = loadUncached(flyerId, pageNumber);
            storeImage(cacheKey, FlyerImageDiskCache.fullName(flyerId, pageNumber), image);
            created.complete(image);
            return image;
        } catch (RuntimeException e) {
            created.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(cacheKey, created);
        }
    }

    private CachedImage cachedImage(String cacheKey, String diskName) {
        CachedImage cached = imageCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        byte[] body = diskCache.read(diskName);
        if (body == null) {
            return null;
        }
        try {
            CachedImage image = new CachedImage(imageMediaType(body), body);
            putImage(cacheKey, image);
            return image;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void storeImage(String cacheKey, String diskName, CachedImage image) {
        putImage(cacheKey, image);
        diskCache.write(diskName, image.body());
    }

    private CachedImage loadUncached(Long flyerId, int pageNumber) {
        Flyer flyer = flyerRepository.findById(flyerId)
                .orElseThrow(() -> new IllegalArgumentException("Nincs ilyen akciós újság."));
        FlyerPage page = flyerPageRepository.findByFlyerIdAndPageNumber(flyerId, pageNumber)
                .orElseThrow(() -> new IllegalArgumentException("Nincs ilyen oldal."));

        String imageUrl = FlyerCatalogParser.resolveAssetUrl(flyer.getOfficialUrl(), page.getImageUrl());
        if (imageUrl == null) {
            imageUrl = lookupPublitasImage(flyer, pageNumber);
        }
        if (FlyerCatalogParser.isAuchanIpaperUrl(flyer.getOfficialUrl())) {
            String fresh = lookupIpaperImage(flyer, pageNumber);
            if (fresh != null) {
                imageUrl = fresh;
            }
        }
        if (imageUrl != null) {
            return fetchPageImage(flyer, pageNumber, imageUrl);
        }
        if (flyer.getPdfUrl() != null && !flyer.getPdfUrl().isBlank()) {
            byte[] pdf = pdfCache.computeIfAbsent(flyer.getPdfUrl(), this::fetchAllowedBytes);
            byte[] png = pdfExtractor.renderPagePng(pdf, pageNumber);
            if (png.length == 0) {
                throw new IllegalArgumentException("Az oldal nem jeleníthető meg.");
            }
            return new CachedImage(MediaType.IMAGE_PNG, png);
        }
        throw new IllegalArgumentException("Ehhez az oldalhoz nincs megjeleníthető kép.");
    }

    static byte[] writeJpeg(BufferedImage image, float quality) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) {
                return new byte[0];
            }
            ImageWriter writer = writers.next();
            try (ImageOutputStream output = ImageIO.createImageOutputStream(buffer)) {
                writer.setOutput(output);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(quality);
                }
                BufferedImage rgb = image;
                if (image.getType() != BufferedImage.TYPE_INT_RGB) {
                    rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
                    Graphics2D graphics = rgb.createGraphics();
                    graphics.drawImage(image, 0, 0, Color.WHITE, null);
                    graphics.dispose();
                }
                writer.write(null, new IIOImage(rgb, null, null), param);
            } finally {
                writer.dispose();
            }
            return buffer.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        }
    }

    static byte[] thumbnailJpeg(byte[] source, int maxWidth) {
        try {
            BufferedImage image = readBoundedImage(source);
            if (image == null || image.getWidth() < 1 || image.getHeight() < 1 || maxWidth < 1) {
                return new byte[0];
            }
            int targetWidth = Math.min(maxWidth, image.getWidth());
            int targetHeight = Math.max(1, image.getHeight() * targetWidth / image.getWidth());
            BufferedImage scaled = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = scaled.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, targetWidth, targetHeight, Color.WHITE, null);
            graphics.dispose();
            return writeJpeg(scaled, 0.72f);
        } catch (Exception e) {
            return new byte[0];
        }
    }

    private String lookupPublitasImage(Flyer flyer, int pageNumber) {
        String official = flyer.getOfficialUrl();
        if (!FlyerUrlPolicy.isAllowed(official)) {
            return null;
        }
        String key = official + ":" + pageNumber;
        String cached = spreadsImageCache.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            String base = official.endsWith("/") ? official : official + "/";
            String spreadsUrl = base + "spreads.json";
            FlyerUrlPolicy.assertAllowed(spreadsUrl);
            String spreadsJson = httpClient.getText(spreadsUrl);
            FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                    flyer.getStore(), flyer.getTitle(), official, flyer.getPdfUrl(), "lookup", null, null);
            FlyerCatalogParser.ParsedCatalog catalog = parser.parsePublitas(paper, null, spreadsJson);
            catalog.pages().forEach(parsed -> {
                if (parsed.imageUrl() != null) {
                    spreadsImageCache.put(official + ":" + parsed.pageNumber(), parsed.imageUrl());
                }
            });
        } catch (Exception ignored) {
            return null;
        }
        return spreadsImageCache.get(key);
    }

    private String lookupIpaperImage(Flyer flyer, int pageNumber) {
        String official = flyer.getOfficialUrl();
        if (!FlyerCatalogParser.isAuchanIpaperUrl(official) || !FlyerUrlPolicy.isAllowed(official)) {
            return null;
        }
        String key = official + ":" + pageNumber;
        String cached = spreadsImageCache.get(key);
        if (signedUrlUsable(cached, Instant.now())) {
            return cached;
        }
        spreadsImageCache.remove(key);
        try {
            FlyerUrlPolicy.assertAllowed(official);
            String html = httpClient.getText(official);
            FlyerCatalogParser.DiscoveredPaper paper = new FlyerCatalogParser.DiscoveredPaper(
                    flyer.getStore(), flyer.getTitle(), official, flyer.getPdfUrl(), "lookup", null, null);
            FlyerCatalogParser.ParsedCatalog catalog = parser.parseAuchanIpaper(paper, html);
            catalog.pages().forEach(parsed -> {
                if (parsed.imageUrl() != null) {
                    spreadsImageCache.put(official + ":" + parsed.pageNumber(), parsed.imageUrl());
                }
            });
        } catch (Exception ignored) {
            return null;
        }
        return spreadsImageCache.get(key);
    }

    private CachedImage withPennyTextLayer(CachedImage base, String imageUrl, String referer) {
        String overlayUrl = FlyerCatalogParser.pennyTextLayerUrl(imageUrl);
        if (overlayUrl == null) {
            return base;
        }
        try {
            CachedImage overlay = fetchAllowed(overlayUrl, referer);
            byte[] combined = overlayImages(base.body(), overlay.body());
            if (combined.length > 32) {
                return new CachedImage(MediaType.IMAGE_JPEG, combined);
            }
        } catch (Exception ignored) {
            // Fall back to the photo layer if the text overlay is missing.
        }
        return base;
    }

    static byte[] overlayImages(byte[] baseBytes, byte[] overlayBytes) {
        try {
            BufferedImage base = readBoundedImage(baseBytes);
            BufferedImage overlay = readBoundedImage(overlayBytes);
            if (base == null || overlay == null
                    || tooLarge(base) || tooLarge(overlay)) {
                return new byte[0];
            }
            BufferedImage out = new BufferedImage(base.getWidth(), base.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = out.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(base, 0, 0, base.getWidth(), base.getHeight(), null);
            graphics.setComposite(AlphaComposite.SrcOver);
            graphics.drawImage(overlay, 0, 0, base.getWidth(), base.getHeight(), null);
            graphics.dispose();
            return writeJpeg(out, 0.92f);
        } catch (Exception e) {
            return new byte[0];
        }
    }

    private CachedImage fetchPageImage(Flyer flyer, int pageNumber, String imageUrl) {
        List<String> candidates = FlyerCatalogParser.pennyPhotoCandidates(imageUrl);
        if (candidates.isEmpty()) {
            candidates = List.of(imageUrl);
        }
        RuntimeException last = null;
        for (String candidate : candidates) {
            try {
                return fetchPageImageOnce(flyer, pageNumber, candidate);
            } catch (RuntimeException ex) {
                last = ex;
            }
        }
        throw last == null ? new IllegalArgumentException("Az oldal nem jeleníthető meg.") : last;
    }

    private CachedImage fetchPageImageOnce(Flyer flyer, int pageNumber, String imageUrl) {
        try {
            return withPennyTextLayer(fetchAllowed(imageUrl, flyer.getOfficialUrl()), imageUrl, flyer.getOfficialUrl());
        } catch (RuntimeException first) {
            if (!FlyerCatalogParser.isAuchanIpaperUrl(flyer.getOfficialUrl())) {
                throw first;
            }
            invalidateSignedUrls(flyer.getOfficialUrl());
            String fresh = lookupIpaperImage(flyer, pageNumber);
            if (fresh == null || fresh.equals(imageUrl)) {
                throw first;
            }
            return withPennyTextLayer(fetchAllowed(fresh, flyer.getOfficialUrl()), fresh, flyer.getOfficialUrl());
        }
    }

    private void invalidateSignedUrls(String official) {
        String prefix = official + ":";
        spreadsImageCache.keySet().removeIf(key -> key.startsWith(prefix));
    }

    static boolean signedUrlUsable(String url, Instant now) {
        if (url == null || url.isBlank()) {
            return false;
        }
        int marker = url.indexOf("expires=");
        if (marker < 0) {
            return true;
        }
        int start = marker + "expires=".length();
        int end = start;
        while (end < url.length() && Character.isDigit(url.charAt(end))) {
            end++;
        }
        if (end == start) {
            return false;
        }
        long expires = Long.parseLong(url.substring(start, end));
        return expires > now.plusSeconds(300).getEpochSecond();
    }

    private CachedImage fetchAllowed(String url, String referer) {
        FlyerUrlPolicy.assertAllowed(url);
        ResponseEntity<byte[]> remote = httpClient.getBytesWithHeaders(url, referer);
        byte[] body = remote.getBody() == null ? new byte[0] : remote.getBody();
        if (body.length < 32) {
            throw new IllegalArgumentException("Az oldal nem jeleníthető meg.");
        }
        return new CachedImage(imageMediaType(body), body);
    }

    private byte[] fetchAllowedBytes(String url) {
        FlyerUrlPolicy.assertAllowed(url);
        String referer = tescoReferer(url);
        if (referer != null) {
            byte[] body = httpClient.getBytes(url, referer);
            return body == null ? new byte[0] : body;
        }
        return httpClient.getBytes(url);
    }

    private static String tescoReferer(String url) {
        if (url != null && (url.contains("tesco.com") || url.contains("tesco.hu"))) {
            return "https://www.tesco.hu/akciok/katalogusok";
        }
        return null;
    }

    private void putImage(String key, CachedImage image) {
        CachedImage previous = imageCache.put(key, image);
        if (previous != null) {
            cacheBytes.addAndGet(-previous.body().length);
        }
        cacheBytes.addAndGet(image.body().length);
        evictMemoryIfNeeded(key);
    }

    private void evictMemoryIfNeeded(String keepKey) {
        while ((imageCache.size() > MAX_CACHE_ENTRIES || cacheBytes.get() > MAX_CACHE_BYTES)
                && imageCache.size() > 1) {
            String victim = pickVictim(keepKey, false);
            if (victim == null) {
                victim = pickVictim(keepKey, true);
            }
            if (victim == null) {
                return;
            }
            CachedImage removed = imageCache.remove(victim);
            if (removed != null) {
                cacheBytes.addAndGet(-removed.body().length);
            }
        }
    }

    private String pickVictim(String keepKey, boolean thumbs) {
        for (String existing : imageCache.keySet()) {
            if (existing.equals(keepKey)) {
                continue;
            }
            if (thumbs == existing.contains(":w")) {
                return existing;
            }
        }
        return null;
    }

    private static ResponseEntity<byte[]> respond(CachedImage image) {
        return ResponseEntity.ok()
                .contentType(image.type())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                .body(image.body());
    }

    static MediaType imageMediaType(byte[] body) {
        if (startsWith(body, JPEG_MAGIC)) {
            return MediaType.IMAGE_JPEG;
        }
        if (startsWith(body, PNG_MAGIC)) {
            return MediaType.IMAGE_PNG;
        }
        if (startsWith(body, GIF_MAGIC)) {
            return MediaType.IMAGE_GIF;
        }
        if (isWebp(body)) {
            return MediaType.parseMediaType("image/webp");
        }
        throw new IllegalArgumentException("Az oldal nem jeleníthető meg.");
    }

    private static boolean startsWith(byte[] body, byte[] magic) {
        if (body == null || body.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (body[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isWebp(byte[] body) {
        return body != null
                && body.length >= 12
                && body[0] == 'R' && body[1] == 'I' && body[2] == 'F' && body[3] == 'F'
                && body[8] == 'W' && body[9] == 'E' && body[10] == 'B' && body[11] == 'P';
    }

    static BufferedImage readBoundedImage(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1
                        || width > FlyerUrlPolicy.MAX_IMAGE_EDGE
                        || height > FlyerUrlPolicy.MAX_IMAGE_EDGE) {
                    return null;
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    private static boolean tooLarge(BufferedImage image) {
        return image.getWidth() > FlyerUrlPolicy.MAX_IMAGE_EDGE
                || image.getHeight() > FlyerUrlPolicy.MAX_IMAGE_EDGE;
    }

    static void assertAllowed(String url) {
        FlyerUrlPolicy.assertAllowed(url);
    }
}
