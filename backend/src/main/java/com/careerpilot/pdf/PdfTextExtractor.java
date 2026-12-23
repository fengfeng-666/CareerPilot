package com.careerpilot.pdf;

import com.careerpilot.common.ApiException;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Component;

/** Text only: never renders pages, follows links, or opens embedded attachments. */
@Component
public class PdfTextExtractor {
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    public static final int MAX_PAGES = 10;
    public static final int MAX_CHARS = 80_000;

    public record Page(int number, String text) {}
    public record Extracted(List<Page> pages, boolean emptyPages) {}

    public Extracted extract(byte[] bytes) {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
        try (var document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted() || !document.getCurrentAccessPermission().canExtractContent())
                throw new ApiException(422, "PDF_ENCRYPTED", "暂不支持加密或禁止提取文字的 PDF，请上传未加密版本。");
            int count = document.getNumberOfPages();
            if (count < 1 || count > MAX_PAGES)
                throw new ApiException(422, "PDF_PAGE_LIMIT", "PDF 应为 1–10 页。");
            var pages = new ArrayList<Page>();
            int characters = 0;
            boolean empty = false;
            for (int page = 1; page <= count; page++) {
                checkDeadline(deadline);
                var stripper = new BoundedStripper(deadline);
                stripper.setSortByPosition(true);
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                var writer = new LimitedWriter(MAX_CHARS - characters);
                stripper.writeText(document, writer);
                String text = writer.toString().replace("\r\n", "\n").replace('\r', '\n')
                        .replace('\u0000', ' ').strip();
                characters += text.length();
                if (text.codePoints().filter(Character::isLetterOrDigit).count() < 3) empty = true;
                if (!text.isBlank()) pages.add(new Page(page, text));
            }
            String all = pages.stream().map(Page::text).collect(java.util.stream.Collectors.joining("\n"));
            if (all.codePoints().filter(Character::isLetterOrDigit).count() < 10)
                throw new ApiException(422, "PDF_NO_TEXT", "未提取到足够文字；扫描件暂不支持，请上传文本型 PDF 或手工填写。");
            if (all.chars().filter(c -> c == '\uFFFD').count() > Math.max(5, all.length() / 20))
                throw new ApiException(422, "PDF_UNREADABLE_TEXT", "PDF 文字编码无法可靠识别，请更换文件或手工填写。");
            return new Extracted(List.copyOf(pages), empty);
        } catch (InvalidPasswordException failure) {
            throw new ApiException(422, "PDF_ENCRYPTED", "暂不支持加密 PDF，请上传未加密版本。");
        } catch (IOException failure) {
            throw new ApiException(422, "PDF_INVALID", "PDF 已损坏或无法读取，请更换文件。");
        }
    }

    private static void checkDeadline(long deadline) {
        if (Thread.currentThread().isInterrupted() || System.nanoTime() > deadline)
            throw new ApiException(422, "PDF_TIMEOUT", "PDF 解析超时，请简化文件或手工填写。");
    }

    private static final class BoundedStripper extends PDFTextStripper {
        private final long deadline;
        private int positions;

        BoundedStripper(long deadline) {
            this.deadline = deadline;
        }

        @Override
        protected void processTextPosition(TextPosition text) {
            checkDeadline(deadline);
            if (++positions > MAX_CHARS * 2)
                throw new ApiException(422, "PDF_TEXT_LIMIT", "PDF 文字过多，请简化文件。");
            super.processTextPosition(text);
        }
    }

    private static final class LimitedWriter extends Writer {
        private final StringBuilder text = new StringBuilder();
        private final int limit;

        LimitedWriter(int limit) {
            this.limit = limit;
        }

        @Override
        public void write(char[] chars, int offset, int length) {
            if (text.length() + length > limit)
                throw new ApiException(422, "PDF_TEXT_LIMIT", "PDF 提取文字不得超过 80000 字符。");
            text.append(chars, offset, length);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}

        @Override
        public String toString() {
            return text.toString();
        }
    }
}
