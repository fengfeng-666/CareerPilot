package com.careerpilot.pdf;

import com.careerpilot.CareerPilotApplication;
import com.careerpilot.common.ApiException;
import com.careerpilot.common.JsonCodec;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/** Limits parser heap and wall-clock time, including PDFBox's loading/decompression phase. */
@Component
public class PdfExtractionProcess {
    private static final int MAX_OUTPUT = 600_000;
    private final JsonCodec json;
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "pdf-process-timeout");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<Process> running = ConcurrentHashMap.newKeySet();

    public PdfExtractionProcess(JsonCodec json) {
        this.json = json;
    }

    public PdfTextExtractor.Extracted extract(byte[] bytes) {
        Process process = null;
        ScheduledFuture<?> timeout = null;
        var timedOut = new AtomicBoolean(false);
        try {
            process = new ProcessBuilder(command()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            running.add(process);
            Process child = process;
            timeout = watchdog.schedule(() -> {
                timedOut.set(true);
                child.destroyForcibly();
            }, 25, TimeUnit.SECONDS);
            try (var input = child.getOutputStream()) {
                input.write(bytes);
            }
            byte[] output;
            try (var stream = child.getInputStream()) {
                output = stream.readNBytes(MAX_OUTPUT + 1);
            }
            if (output.length > MAX_OUTPUT)
                throw new ApiException(422, "PDF_TEXT_LIMIT", "PDF 提取内容过多，请简化文件。");
            if (!child.waitFor(2, TimeUnit.SECONDS) || timedOut.get()) throw timeout();
            if (child.exitValue() != 0)
                throw new ApiException(422, "PDF_RESOURCE_LIMIT", "PDF 无法在资源限制内解析，请简化文件或手工填写。");
            var result = json.read(new String(output, StandardCharsets.UTF_8));
            if (result.has("error"))
                throw new ApiException(422, result.path("error").path("code").asString(), result.path("error").path("message").asString());
            var pages = new ArrayList<PdfTextExtractor.Page>();
            for (var page : result.path("pages"))
                pages.add(new PdfTextExtractor.Page(page.path("number").asInt(), page.path("text").asString()));
            if (pages.isEmpty())
                throw new ApiException(422, "PDF_NO_TEXT", "未提取到文字，请上传文本型 PDF 或手工填写。");
            return new PdfTextExtractor.Extracted(List.copyOf(pages), result.path("emptyPages").asBoolean());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw timeout();
        } catch (IOException failure) {
            if (timedOut.get()) throw timeout();
            throw new ApiException(422, "PDF_PROCESS_FAILED", "PDF 解析进程不可用，请稍后重试或手工填写。");
        } finally {
            if (timeout != null) timeout.cancel(false);
            if (process != null) {
                process.destroyForcibly();
                running.remove(process);
            }
        }
    }

    private ApiException timeout() {
        return new ApiException(422, "PDF_TIMEOUT", "PDF 解析超时，请简化文件或手工填写。");
    }

    public static List<String> command() {
        String java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var command = new ArrayList<>(List.of(java, "-Xmx128m", "-XX:MaxMetaspaceSize=96m", "-XX:+ExitOnOutOfMemoryError"));
        if (!classpath.contains(File.pathSeparator) && classpath.endsWith(".jar")) {
            command.addAll(List.of("-jar", classpath));
        } else {
            command.addAll(List.of("-cp", classpath, CareerPilotApplication.class.getName()));
        }
        command.add("--pdf-extract-worker");
        return command;
    }

    /** Child mode has no Spring context, web listener, database connection or model invocation. */
    public static void childMain() throws IOException {
        PrintStream protocol = System.out;
        System.setOut(new PrintStream(OutputStream.nullOutputStream()));
        var json = new JsonCodec();
        Object result;
        try {
            byte[] bytes = System.in.readNBytes(PdfTextExtractor.MAX_BYTES + 1);
            if (bytes.length > PdfTextExtractor.MAX_BYTES)
                throw new ApiException(422, "FILE_TOO_LARGE", "PDF 文件不得超过 2MB。");
            var extracted = new PdfTextExtractor().extract(bytes);
            result = Map.of("pages", extracted.pages(), "emptyPages", extracted.emptyPages());
        } catch (ApiException failure) {
            result = Map.of("error", Map.of("code", failure.code(), "message", failure.getMessage()));
        } catch (RuntimeException failure) {
            result = Map.of("error", Map.of("code", "PDF_INVALID", "message", "PDF 无法可靠解析，请更换文件或手工填写。"));
        }
        protocol.write(json.write(result).getBytes(StandardCharsets.UTF_8));
        protocol.flush();
    }

    @PreDestroy
    void close() {
        running.forEach(Process::destroyForcibly);
        watchdog.shutdownNow();
    }
}
