package com.hrrag.service.document;

import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * 文档正文抽取器：统一处理 PDF / DOCX / HTML / TXT / MD 五种来源。
 *
 * <p>PDF 使用 PDFBox 逐页抽取，保留分页信息，便于后续按"页眉页脚重复行"做清洗；
 * DOCX 使用 POI 读取段落与表格；HTML 使用 Jsoup 剔除脚本、导航、页脚等噪声节点。</p>
 */
@Slf4j
@Component
public class DocumentTextExtractor {

    /** 抽取结果 */
    public record Extracted(String title, String text, int pageCount) {
    }

    /**
     * 按文件类型抽取正文。
     *
     * @param file     本地文件
     * @param fileType 扩展名（pdf/docx/html/txt/md）
     * @param fallbackTitle 无法从文件中解析标题时的兜底标题
     */
    public Extracted extract(File file, String fileType, String fallbackTitle) {
        if (!file.exists()) {
            throw new BizException(ResultCode.DOC_PARSE_FAILED, "源文件不存在");
        }
        String type = StringUtils.hasText(fileType) ? fileType.toLowerCase() : "";
        try {
            return switch (type) {
                case "pdf" -> extractPdf(file, fallbackTitle);
                case "docx", "doc" -> extractDocx(file, fallbackTitle);
                case "html", "htm" -> extractHtml(file, fallbackTitle);
                case "txt", "md" -> extractPlain(file, fallbackTitle);
                default -> throw new BizException(ResultCode.FILE_TYPE_UNSUPPORTED, "不支持的文件类型: " + type);
            };
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("文档解析失败: {}", file.getName(), e);
            throw new BizException(ResultCode.DOC_PARSE_FAILED, "解析失败: " + e.getMessage());
        }
    }

    /** 从网页 HTML 字符串抽取正文（爬虫模块使用，不需要落盘） */
    public Extracted extractHtmlContent(String html, String url) {
        Document doc = Jsoup.parse(html, url);
        String title = doc.title();
        doc.select("script,style,nav,header,footer,aside,noscript,iframe,.nav,.footer,.header,.sidebar,.breadcrumb")
                .remove();
        // 优先取语义化正文容器，取不到再退回 body
        Element main = doc.selectFirst("article");
        if (main == null) {
            main = doc.selectFirst("div.content, div.article, div.main, div#content");
        }
        if (main == null) {
            main = doc.body();
        }
        String text = main == null ? "" : main.text();
        // 网页正文按段落重新换行：块级标签前后补换行，提升切片质量
        if (main != null) {
            main.select("p,div,br,li,h1,h2,h3,h4,tr").forEach(e -> e.appendText("\n"));
            text = main.wholeText();
        }
        return new Extracted(StringUtils.hasText(title) ? title.trim() : url, text, 1);
    }

    /* ------------------------------ 各类型实现 ------------------------------ */

    private Extracted extractPdf(File file, String fallbackTitle) throws Exception {
        try (PDDocument document = PDDocument.load(file)) {
            int pages = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            StringBuilder sb = new StringBuilder();
            // 逐页抽取：分页符保留为换行，供 TextCleaner 识别页眉页脚
            for (int i = 1; i <= pages; i++) {
                stripper.setStartPage(i);
                stripper.setEndPage(i);
                sb.append(stripper.getText(document)).append('\n');
            }
            String title = StringUtils.hasText(document.getDocumentInformation().getTitle())
                    ? document.getDocumentInformation().getTitle() : fallbackTitle;
            return new Extracted(title, sb.toString(), pages);
        }
    }

    private Extracted extractDocx(File file, String fallbackTitle) throws Exception {
        try (InputStream in = new FileInputStream(file);
             XWPFDocument doc = new XWPFDocument(in)) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) {
                String text = p.getText();
                if (StringUtils.hasText(text)) {
                    sb.append(text.trim()).append('\n');
                }
            }
            // 国标文档中大量条款写在表格里，必须一并抽取
            for (XWPFTable table : doc.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    StringBuilder rowText = new StringBuilder();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        rowText.append(cell.getText().trim()).append(" | ");
                    }
                    sb.append(rowText).append('\n');
                }
            }
            return new Extracted(fallbackTitle, sb.toString(), 1);
        }
    }

    private Extracted extractHtml(File file, String fallbackTitle) throws Exception {
        Document doc = Jsoup.parse(file, "UTF-8");
        String title = StringUtils.hasText(doc.title()) ? doc.title() : fallbackTitle;
        doc.select("script,style,nav,header,footer,aside,noscript").remove();
        return new Extracted(title, doc.body() == null ? "" : doc.body().text(), 1);
    }

    private Extracted extractPlain(File file, String fallbackTitle) throws Exception {
        String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        // 兼容 GBK 编码的旧文本文件
        if (text.contains("\uFFFD")) {
            text = Files.readString(file.toPath(), java.nio.charset.Charset.forName("GBK"));
        }
        List<String> lines = text.lines().toList();
        String title = lines.stream().findFirst().filter(StringUtils::hasText).orElse(fallbackTitle);
        return new Extracted(title.length() > 60 ? fallbackTitle : title, text, 1);
    }
}
