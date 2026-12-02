package com.example.duty.common;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 导入读表：把 xlsx / xls / csv 读成「表头 + 数据行」。
 *
 * <p>表头按**列名**匹配，列顺序可以任意调换；空列名记 {@code null}，调用方据此忽略该列。
 * 与 {@code PersonService} 的读表口径一致（csv 支持双引号包裹与 "" 转义，UTF-8 优先、GBK 兜底）。
 */
public final class SheetReader {

    private SheetReader() {
    }

    /** 表头（列 index → 列名）+ 数据行（带 Excel 1-based 行号）。 */
    public record SheetData(List<String> headers, List<Line> rows) {
    }

    /** 一行数据：{@code rowNo} 是 Excel 里的 1-based 行号，错误明细按它指位。 */
    public record Line(int rowNo, List<String> cells) {
    }

    public static SheetData read(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (name.endsWith(".csv") || name.endsWith(".txt")) {
            return readCsv(file.getInputStream());
        }
        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            int headIdx = sheet.getFirstRowNum();
            Row head = sheet.getRow(headIdx);
            if (head == null) {
                throw new BizException(BizException.BAD_REQUEST, "文件为空，没有可导入的行");
            }
            List<String> headers = new ArrayList<>();
            for (int i = 0; i < head.getLastCellNum(); i++) {
                Cell c = head.getCell(i);
                String v = c == null ? null : fmt.formatCellValue(c);
                headers.add(v == null || v.isBlank() ? null : v.trim());
            }
            List<Line> rows = new ArrayList<>();
            for (int r = headIdx + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                List<String> cells = new ArrayList<>();
                for (int i = 0; i < headers.size(); i++) {
                    Cell c = row == null ? null : row.getCell(i);
                    cells.add(c == null ? null : fmt.formatCellValue(c));
                }
                rows.add(new Line(r + 1, cells));
            }
            return new SheetData(headers, rows);
        }
    }

    private static SheetData readCsv(InputStream in) throws IOException {
        byte[] bytes = in.readAllBytes();
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.contains("\uFFFD")) {
            text = new String(bytes, Charset.forName("GBK"));
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        List<List<String>> out = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(ch);
                }
                continue;
            }
            if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\r') {
                // 忽略，等 \n
            } else if (ch == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                out.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(ch);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            out.add(row);
        }
        if (out.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "文件为空，没有可导入的行");
        }
        List<String> head = out.get(0);
        List<String> headers = new ArrayList<>(head.size());
        for (String h : head) {
            headers.add(h == null || h.isBlank() ? null : h.trim());
        }
        List<Line> rows = new ArrayList<>(Math.max(0, out.size() - 1));
        for (int r = 1; r < out.size(); r++) {
            rows.add(new Line(r + 1, out.get(r)));
        }
        return new SheetData(headers, rows);
    }
}
