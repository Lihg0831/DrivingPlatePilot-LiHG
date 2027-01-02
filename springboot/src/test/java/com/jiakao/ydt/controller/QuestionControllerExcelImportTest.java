package com.jiakao.ydt.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionControllerExcelImportTest {

    @Test
    void importsXlsxWithHeaderAliasesNumericAndFormulaCellsAndSkipsBlankRows() throws Exception {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        when(mapper.insert(any())).thenReturn(1);
        QuestionController controller = new QuestionController(mapper, mock(QuestionQueryService.class));

        byte[] bytes;
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("questions");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("subject");
            header.createCell(1).setCellValue("q_type");
            header.createCell(2).setCellValue("题干");
            header.createCell(3).setCellValue("option_a");
            header.createCell(4).setCellValue("option_b");
            header.createCell(5).setCellValue("answer");
            header.createCell(6).setCellValue("chapter");

            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue(1);
            r1.createCell(1).setCellValue(1);
            r1.createCell(2).setCellValue("前方路口禁止掉头标志表示什么？");
            r1.createCell(3).setCellValue("禁止掉头");
            r1.createCell(4).setCellValue("允许掉头");
            r1.createCell(5).setCellValue("a");
            r1.createCell(6).setCellValue("交通标志");

            // Blank row in the middle should be skipped
            sheet.createRow(2);

            Row r3 = sheet.createRow(3);
            r3.createCell(0).setCellFormula("2+2");
            r3.createCell(1).setCellValue("2");
            r3.createCell(2).setCellValue("夜间会车应当提前改用近光灯。");
            r3.createCell(3).setCellValue("正确");
            r3.createCell(4).setCellValue("错误");
            r3.createCell(5).setCellValue("A");
            r3.createCell(6).setCellValue("文明驾驶");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            bytes = out.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile(
                "file", "questions.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        R<Void> res = controller.importExcel(file);
        assertThat(res.getCode()).isZero();

        ArgumentCaptor<BizQuestion> captor = ArgumentCaptor.forClass(BizQuestion.class);
        verify(mapper, times(2)).insert(captor.capture());
        List<BizQuestion> inserted = captor.getAllValues();
        assertThat(inserted.get(0).getSubject()).isEqualTo(1);
        assertThat(inserted.get(0).getQType()).isEqualTo(1);
        assertThat(inserted.get(0).getAnswer()).isEqualTo("A");
        assertThat(inserted.get(1).getSubject()).isEqualTo(4);
        assertThat(inserted.get(1).getQType()).isEqualTo(2);
    }

    @Test
    void supportsLegacyXlsAndRejectsEmptyOrInvalidRows() throws Exception {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        when(mapper.insert(any())).thenReturn(1);
        QuestionController controller = new QuestionController(mapper, mock(QuestionQueryService.class));

        byte[] xlsBytes;
        try (Workbook wb = new HSSFWorkbook()) {
            Sheet sheet = wb.createSheet();
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("subject");
            header.createCell(1).setCellValue("qType");
            header.createCell(2).setCellValue("title");
            header.createCell(3).setCellValue("answer");

            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(1);
            row.createCell(1).setCellValue(1);
            row.createCell(2).setCellValue("红灯亮时车辆应当停在停止线以外。");
            row.createCell(3).setCellValue("B");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            xlsBytes = out.toByteArray();
        }
        MockMultipartFile xlsFile = new MockMultipartFile(
                "file", "questions.xls", "application/vnd.ms-excel", xlsBytes);
        assertThat(controller.importExcel(xlsFile).getCode()).isZero();

        byte[] emptyBytes;
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet();
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("subject");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            emptyBytes = out.toByteArray();
        }
        MockMultipartFile emptyFile = new MockMultipartFile(
                "file", "empty.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", emptyBytes);
        assertThatThrownBy(() -> controller.importExcel(emptyFile))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("空");
    }
}
