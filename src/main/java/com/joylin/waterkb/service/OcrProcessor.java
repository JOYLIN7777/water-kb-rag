package com.joylin.waterkb.service;

import com.joylin.waterkb.common.OcrQuality;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * OCR 识别：扫描版 PDF 先转图片，再交 tesseract 识别。
 */
@Component
public class OcrProcessor {

    private static final Logger log = LoggerFactory.getLogger(OcrProcessor.class);

    /**
     * OCR 外部进程超时秒数。
     */
    private static final long OCR_TIMEOUT_SECONDS = 60;

    /**
     * 外部进程输出上限。
     */
    private static final int OCR_OUTPUT_LIMIT = 10 * 1024 * 1024;

    /**
     * 识别结果总量上限，避免多页扫描件卡死上传。
     */
    private static final int MAX_OCR_CHARS = 2_000_000;

    /**
     * 识别扫描件或图片中的文字。
     */
    public String ocr(String fileName, byte[] bytes, String ext) {
        Path dir = null;
        try {
            dir = Files.createTempDirectory("rag-ocr-");
            Path src = dir.resolve("input." + ext);
            Files.write(src, bytes);
            List<Path> images = new ArrayList<>();
            if ("pdf".equals(ext)) {
                // pdftoppm -r 200 -png input.pdf page → page-1.png / page-2.png …
                run(dir, "pdftoppm", "-r", "200", "-png", src.toString(), dir.resolve("page").toString());
                try (Stream<Path> s = Files.list(dir)) {
                    s.filter(p -> p.getFileName().toString().startsWith("page-")
                            && p.getFileName().toString().endsWith(".png")).forEach(images::add);
                }
            } else {
                images.add(src);
            }
            images.sort(Comparator.comparing(p -> p.getFileName().toString()));
            StringBuilder sb = new StringBuilder();
            for (Path img : images) {
                // --psm 11：稀疏文本模式，比 psm 6（统一文本块）更适合工程图 / 示意图上的零散标注
                String txt = run(dir, "tesseract", img.toString(), "stdout", "-l", "chi_sim+eng", "--psm", "11");
                if (txt != null && !txt.isBlank()) {
                    sb.append(txt).append('\n');
                }
                if (sb.length() > MAX_OCR_CHARS) {
                    break;
                }
            }
            log.info("OCR 完成：{}，识别 {} 页 / {} 字", fileName, images.size(), sb.length());
            // 工程图 / 示意图 OCR 出来常是 "=" "ee" 这类噪声，入库会污染检索
            String result = sb.toString();
            if (OcrQuality.isGarbage(result)) {
                String preview = result.trim().replace("\n", " ");
                log.warn("OCR 结果判为噪声（可能是工程图/示意图，无可识别文字）：{}，内容：{}",
                        fileName, preview.substring(0, Math.min(60, preview.length())));
                return "";
            }
            return result;
        } catch (Exception e) {
            log.warn("OCR 失败：{}（{}）", fileName, e.getMessage());
            return "";
        } finally {
            cleanup(dir);
        }
    }

    private void cleanup(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception e) {
                    log.warn("删除临时文件失败：{}", p, e);
                }
            });
        } catch (Exception e) {
            log.warn("遍历临时目录失败：{}", dir, e);
        }
        try {
            Files.deleteIfExists(dir);
        } catch (Exception e) {
            log.warn("删除临时目录失败：{}", dir, e);
        }
    }

    private String run(Path dir, String... cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true);
        Process proc = pb.start();
        // 读取放到守护线程：进程卡住时主线程超时后 destroyForcibly 会让流 EOF，
        // 避免 readNBytes 在请求线程上无限阻塞
        Future<byte[]> outFuture = CompletableFuture.supplyAsync(() -> {
            try (InputStream in = proc.getInputStream()) {
                return in.readNBytes(OCR_OUTPUT_LIMIT);
            } catch (Exception e) {
                return new byte[0];
            }
        });
        try {
            if (!proc.waitFor(OCR_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IllegalStateException(cmd[0] + " 超时（" + OCR_TIMEOUT_SECONDS + "s），已强制终止");
            }
            String out = new String(outFuture.get(5, TimeUnit.SECONDS), StandardCharsets.UTF_8);
            if (proc.exitValue() != 0) {
                throw new IllegalStateException(cmd[0] + " 退出码 " + proc.exitValue() + "：" + out.trim());
            }
            return out;
        } finally {
            if (proc.isAlive()) {
                proc.destroyForcibly();
            }
        }
    }
}
