package com.jiakao.ydt.rag.doc;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RagProperties;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentParserAndChunkerTest {

    private RagProperties ragProperties;
    private DocumentParserService parser;
    private DocumentTextChunker chunker;

    @BeforeEach
    void setUp() {
        ragProperties = new RagProperties();
        parser = new DocumentParserService(ragProperties);
        chunker = new DocumentTextChunker(ragProperties);
    }

    @Test
    void parsesMarkdownHeadingsAndChunksWithOverlapAndHeadingMetadata() {
        String md = """
                # 科目二倒车入库指南
                倒车入库是科目二最核心的考试项目。车身出线直接扣100分。中途停车每次扣5分。

                ## 右倒库点位
                观察左后视镜下沿与控制线重合时向右打死方向盘。保持车速平稳不要熄火。
                观察右后视镜车身与库角距离保持约30厘米。车身平行时迅速回正方向盘。
                """;
        MockMultipartFile file = new MockMultipartFile(
                "file", "subject2-guide.md", "text/markdown", md.getBytes(StandardCharsets.UTF_8));

        ParsedDocument parsed = parser.parse(file);
        assertThat(parsed.fileType()).isEqualTo("MD");
        assertThat(parsed.fileSha256()).hasSize(64);
        assertThat(parsed.sections()).hasSizeGreaterThanOrEqualTo(2);

        List<DocumentChunkDraft> chunks = chunker.chunk(parsed, 70, 15);
        assertThat(chunks).hasSizeGreaterThanOrEqualTo(2);
        assertThat(chunks.get(0).heading()).contains("科目二倒车入库指南");
        assertThat(chunks).anySatisfy(c -> assertThat(c.heading()).contains("右倒库点位"));
        assertThat(chunks).allSatisfy(c -> {
            assertThat(c.content()).isNotBlank();
            assertThat(c.contentHash()).hasSize(64);
            assertThat(c.charCount()).isEqualTo(c.content().length());
        });
    }

    @Test
    void parsesRealPdfAndRejectsScannedEmptyPdfAndSpoofedMagicBytes() throws Exception {
        byte[] validPdf = createPdfBytes("Highway visibility under 100m speed limit 40 km/h distance 50m.");
        MockMultipartFile pdfFile = new MockMultipartFile("file", "rules.pdf", "application/pdf", validPdf);

        ParsedDocument parsed = parser.parse(pdfFile);
        assertThat(parsed.fileType()).isEqualTo("PDF");
        assertThat(parsed.sections()).hasSize(1);
        assertThat(parsed.sections().get(0).heading()).isEqualTo("第 1 页");
        assertThat(parsed.sections().get(0).text()).contains("speed limit 40 km/h");

        // Spoofed magic bytes
        MockMultipartFile fakePdf = new MockMultipartFile(
                "file", "fake.pdf", "application/pdf", "not a pdf".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> parser.parse(fakePdf))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("PDF");

        // Empty scanned PDF with no extractable text
        byte[] emptyPdf = createPdfBytes("");
        MockMultipartFile scannedPdf = new MockMultipartFile("file", "scanned.pdf", "application/pdf", emptyPdf);
        assertThatThrownBy(() -> parser.parse(scannedPdf))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("扫描");
    }

    @Test
    void parsesRealDocxParagraphsAndTablesAndStripsTxtUtf8Bom() throws Exception {
        byte[] docxBytes = createDocxBytes("驾校退费规定", "未参加科目一培训全额退费。");
        MockMultipartFile docxFile = new MockMultipartFile(
                "file", "policy.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxBytes);

        ParsedDocument parsedDocx = parser.parse(docxFile);
        assertThat(parsedDocx.fileType()).isEqualTo("DOCX");
        String combined = parsedDocx.sections().stream().map(ParsedDocument.Section::text).reduce("", String::concat);
        assertThat(combined).contains("驾校退费规定").contains("全额退费");

        byte[] txtWithBom = ("\uFEFF科目三灯光模拟：夜间通过急弯坡路交替使用远近光灯。").getBytes(StandardCharsets.UTF_8);
        MockMultipartFile txtFile = new MockMultipartFile("file", "lights.txt", "text/plain", txtWithBom);
        ParsedDocument parsedTxt = parser.parse(txtFile);
        assertThat(parsedTxt.fileType()).isEqualTo("TXT");
        assertThat(parsedTxt.sections().get(0).text()).startsWith("科目三灯光模拟");
    }

    @Test
    void enforcesMaxChunksAndExtractedCharCaps() {
        ragProperties.getDocument().setMaxChunksPerDoc(3);
        String longText = "高速公路行车安全距离保持一百米以上。".repeat(40);
        ParsedDocument parsed = new ParsedDocument(
                "TXT", "a".repeat(64), List.of(new ParsedDocument.Section("正文", longText)));

        assertThatThrownBy(() -> chunker.chunk(parsed, 100, 10))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("切片数");
    }

    private static byte[] createPdfBytes(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            if (text != null && !text.isEmpty()) {
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(50, 700);
                    cs.showText(text);
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] createDocxBytes(String paragraphText, String tableCellText) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph p = doc.createParagraph();
            p.createRun().setText(paragraphText);
            XWPFTable table = doc.createTable(1, 2);
            table.getRow(0).getCell(0).setText("条款");
            table.getRow(0).getCell(1).setText(tableCellText);
            doc.write(out);
            return out.toByteArray();
        }
    }
}
