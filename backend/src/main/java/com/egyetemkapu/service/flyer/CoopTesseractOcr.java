package com.egyetemkapu.service.flyer;

import com.egyetemkapu.service.FlyerCatalogParser.TextRun;
import net.sourceforge.tess4j.ITessAPI;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.Word;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

@Component
public class CoopTesseractOcr implements CoopPageOcr {

    private static final Logger log = LoggerFactory.getLogger(CoopTesseractOcr.class);

    private final Object lock = new Object();
    private Tesseract tesseract;
    private boolean unavailable;

    @Override
    public List<TextRun> read(byte[] image) {
        if (image == null || image.length == 0) {
            return List.of();
        }
        try {
            BufferedImage buffered = ImageIO.read(new ByteArrayInputStream(image));
            if (buffered == null) {
                return List.of();
            }
            Tesseract engine = engine();
            if (engine == null) {
                return List.of();
            }
            int width = buffered.getWidth();
            int height = buffered.getHeight();
            int mid = width / 2;
            int overlap = Math.max(40, width / 12);
            List<TextRun> runs = new ArrayList<>();
            runs.addAll(recognize(engine, buffered, 0, 0, mid + overlap, height));
            runs.addAll(recognize(engine, buffered, Math.max(0, mid - overlap), 0, width - Math.max(0, mid - overlap), height));
            int lowerTop = (int) (height * 0.48);
            runs.addAll(recognize(
                    engine,
                    buffered,
                    Math.max(0, mid - overlap),
                    lowerTop,
                    width - Math.max(0, mid - overlap),
                    height - lowerTop));
            addInvertedDarkBand(engine, buffered, runs);
            return dropCoveredFragments(dedupe(runs));
        } catch (Exception e) {
            log.warn("Coop page OCR failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<TextRun> recognize(Tesseract engine, BufferedImage image, int x, int y, int width, int height) {
        int clippedWidth = Math.min(width, image.getWidth() - x);
        int clippedHeight = Math.min(height, image.getHeight() - y);
        if (clippedWidth < 40 || clippedHeight < 40) {
            return List.of();
        }
        return recognize(engine, image, x, y, width, height, ITessAPI.TessPageSegMode.PSM_SPARSE_TEXT, 40f);
    }

    private List<TextRun> recognize(
            Tesseract engine,
            BufferedImage image,
            int x,
            int y,
            int width,
            int height,
            int pageSegMode,
            float minConfidence) {
        int clippedWidth = Math.min(width, image.getWidth() - x);
        int clippedHeight = Math.min(height, image.getHeight() - y);
        if (clippedWidth < 40 || clippedHeight < 40) {
            return List.of();
        }
        BufferedImage tile = image.getSubimage(x, y, clippedWidth, clippedHeight);
        List<Word> words;
        synchronized (lock) {
            engine.setPageSegMode(pageSegMode);
            words = engine.getWords(tile, ITessAPI.TessPageIteratorLevel.RIL_WORD);
        }
        List<TextRun> runs = new ArrayList<>();
        if (words == null) {
            return runs;
        }
        for (Word word : words) {
            if (word == null || word.getText() == null || word.getConfidence() < minConfidence || word.getBoundingBox() == null) {
                continue;
            }
            String text = word.getText().trim();
            if (text.isBlank()) {
                continue;
            }
            runs.add(new TextRun(
                    x + word.getBoundingBox().x,
                    y + word.getBoundingBox().y,
                    Math.max(1, word.getBoundingBox().width),
                    Math.max(1, word.getBoundingBox().height),
                    text));
        }
        return runs;
    }

    private void addInvertedDarkBand(Tesseract engine, BufferedImage image, List<TextRun> runs) {
        int width = image.getWidth();
        int height = image.getHeight();
        int top = (int) (height * 0.58);
        if (height - top < 40) {
            return;
        }
        BufferedImage band = image.getSubimage(0, top, width, height - top);
        if (meanLuminance(band) >= 125) {
            return;
        }
        BufferedImage copy = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = copy.createGraphics();
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();
        for (int y = top; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = copy.getRGB(x, y);
                int red = (rgb >> 16) & 0xff;
                int green = (rgb >> 8) & 0xff;
                int blue = rgb & 0xff;
                int luminance = (red * 3 + green * 6 + blue) / 10;
                int ink = luminance > 165 ? 0 : 255;
                copy.setRGB(x, y, (ink << 16) | (ink << 8) | ink);
            }
        }
        runs.addAll(recognize(
                engine, copy, 0, top, width, height - top, ITessAPI.TessPageSegMode.PSM_SPARSE_TEXT, 40f));
        runs.addAll(recognize(
                engine, copy, 0, top, width, height - top, ITessAPI.TessPageSegMode.PSM_AUTO, 30f));
    }

    private static int meanLuminance(BufferedImage image) {
        long total = 0;
        int count = 0;
        for (int y = 0; y < image.getHeight(); y += 4) {
            for (int x = 0; x < image.getWidth(); x += 4) {
                int rgb = image.getRGB(x, y);
                int red = (rgb >> 16) & 0xff;
                int green = (rgb >> 8) & 0xff;
                int blue = rgb & 0xff;
                total += (red * 3 + green * 6 + blue) / 10;
                count++;
            }
        }
        return count == 0 ? 255 : (int) (total / count);
    }

    private static List<TextRun> dropCoveredFragments(List<TextRun> runs) {
        List<TextRun> kept = new ArrayList<>();
        for (TextRun run : runs) {
            boolean covered = false;
            for (TextRun other : runs) {
                if (other == run || other.text().length() <= run.text().length()) {
                    continue;
                }
                float overlapX = Math.min(run.right(), other.right()) - Math.max(run.x(), other.x());
                float overlapY = Math.min(run.bottom(), other.bottom()) - Math.max(run.y(), other.y());
                if (overlapX > 0.5f * run.width() && overlapY > 0.5f * run.height()) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                kept.add(run);
            }
        }
        return kept;
    }

    private static List<TextRun> dedupe(List<TextRun> runs) {
        List<TextRun> unique = new ArrayList<>();
        for (TextRun run : runs) {
            boolean duplicate = false;
            for (TextRun kept : unique) {
                float dx = Math.abs(run.centerX() - kept.centerX());
                float dy = Math.abs((run.y() + run.bottom()) / 2f - (kept.y() + kept.bottom()) / 2f);
                if (dx < 18f && dy < 12f && run.text().equalsIgnoreCase(kept.text())) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                unique.add(run);
            }
        }
        return unique;
    }

    private Tesseract engine() {
        synchronized (lock) {
            if (tesseract != null || unavailable) {
                return tesseract;
            }
            try {
                Path data = trainedData();
                Tesseract created = new Tesseract();
                created.setDatapath(data.getParent().toString());
                created.setLanguage("hun");
                created.setOcrEngineMode(ITessAPI.TessOcrEngineMode.OEM_LSTM_ONLY);
                created.setPageSegMode(ITessAPI.TessPageSegMode.PSM_SPARSE_TEXT);
                created.setVariable("user_defined_dpi", "120");
                tesseract = created;
                return tesseract;
            } catch (Exception e) {
                unavailable = true;
                log.warn("Coop OCR is unavailable: {}", e.getMessage());
                return null;
            }
        }
    }

    private static Path trainedData() throws Exception {
        Path dir = Path.of(System.getProperty("java.io.tmpdir"), "egyetemkapu-tessdata");
        Path file = dir.resolve("hun.traineddata");
        if (Files.isRegularFile(file) && Files.size(file) > 1_000_000) {
            return file;
        }
        Files.createDirectories(dir);
        try (InputStream in = CoopTesseractOcr.class.getResourceAsStream("/tessdata/hun.traineddata")) {
            if (in == null) {
                throw new IllegalStateException("hun.traineddata is missing");
            }
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return file;
    }
}
