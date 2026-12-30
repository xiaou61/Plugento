package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/audit-logs")
public class AuditLogController {

    private static final String CSV_HEADER =
            "id,createdAt,actorUsername,actorDisplayName,actorRole,action,description,httpMethod,path,"
                    + "targetType,targetId,statusCode,success,errorMessage,requestJson,changesJson,ip,userAgent";
    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final AuditLogApi auditLogApi;

    public AuditLogController(AuditLogApi auditLogApi) {
        this.auditLogApi = auditLogApi;
    }

    @GetMapping
    public PageResult<AuditLogApi.AuditLogView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Boolean success,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return auditLogApi.list(user.workspaceId(), keyword, action, success, new PageQuery(page, size));
    }

    /**
     * 合规导出（ADR-0071）：按时间/操作者/资源筛选导出审计日志，默认 XLSX（全部按字符串单元格写入，不形成公式），
     * 另支持 CSV（UTF-8 BOM，防公式注入）与 JSON；导出行为本身记 audit.export 审计。
     * 数据为审计表已脱敏内容，不返回未脱敏原文。
     */
    @AuditAction(action = "audit.export", description = "导出审计日志", targetType = "audit-log")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String targetId,
            @RequestParam(defaultValue = "xlsx") String format,
            @RequestParam(defaultValue = "1000") Integer limit) {
        String fmt = format == null ? "xlsx" : format.trim().toLowerCase(Locale.ROOT);
        if (!"xlsx".equals(fmt) && !"csv".equals(fmt) && !"json".equals(fmt)) {
            throw new IllegalArgumentException("format 仅支持 xlsx、csv 或 json");
        }
        AuditLogApi.AuditLogFilter filter = new AuditLogApi.AuditLogFilter(keyword, action, success,
                Utils.parseTimeBound(from, false, "from"), Utils.parseTimeBound(to, true, "to"), actor, targetType, targetId, limit);
        List<AuditLogApi.AuditLogView> rows = auditLogApi.export(user.workspaceId(), filter);
        String filename = "audit-logs-" + Utils.formatStampUtc(Instant.now()) + "." + fmt;
        String disposition = ContentDisposition.attachment().filename(filename).build().toString();
        if ("json".equals(fmt)) {
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                    .body(Utils.stringify(rows).getBytes(StandardCharsets.UTF_8));
        }
        if ("xlsx".equals(fmt)) {
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(XLSX_CONTENT_TYPE))
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                    .body(buildXlsx(rows));
        }
        StringBuilder csv = new StringBuilder("\uFEFF").append(CSV_HEADER).append('\n');
        for (AuditLogApi.AuditLogView row : rows) {
            csv.append(row.id()).append(',')
                    .append(Utils.csvCell(row.createdAt() == null ? null : row.createdAt().toString())).append(',')
                    .append(Utils.csvCell(row.actorUsername())).append(',')
                    .append(Utils.csvCell(row.actorDisplayName())).append(',')
                    .append(Utils.csvCell(row.actorRole())).append(',')
                    .append(Utils.csvCell(row.action())).append(',')
                    .append(Utils.csvCell(row.description())).append(',')
                    .append(Utils.csvCell(row.httpMethod())).append(',')
                    .append(Utils.csvCell(row.path())).append(',')
                    .append(Utils.csvCell(row.targetType())).append(',')
                    .append(Utils.csvCell(row.targetId())).append(',')
                    .append(row.statusCode() == null ? "" : row.statusCode()).append(',')
                    .append(row.success()).append(',')
                    .append(Utils.csvCell(row.errorMessage())).append(',')
                    .append(Utils.csvCell(row.requestJson())).append(',')
                    .append(Utils.csvCell(row.changesJson())).append(',')
                    .append(Utils.csvCell(row.ip())).append(',')
                    .append(Utils.csvCell(row.userAgent()))
                    .append('\n');
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] buildXlsx(List<AuditLogApi.AuditLogView> rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("audit-logs");
            Row header = sheet.createRow(0);
            String[] columns = CSV_HEADER.split(",");
            for (int i = 0; i < columns.length; i++) {
                header.createCell(i).setCellValue(columns[i]);
            }
            int index = 1;
            for (AuditLogApi.AuditLogView row : rows) {
                Row line = sheet.createRow(index++);
                String[] values = {
                        String.valueOf(row.id()),
                        row.createdAt() == null ? "" : row.createdAt().toString(),
                        row.actorUsername(),
                        row.actorDisplayName(),
                        row.actorRole(),
                        row.action(),
                        row.description(),
                        row.httpMethod(),
                        row.path(),
                        row.targetType(),
                        row.targetId(),
                        row.statusCode() == null ? "" : String.valueOf(row.statusCode()),
                        String.valueOf(row.success()),
                        row.errorMessage(),
                        row.requestJson(),
                        row.changesJson(),
                        row.ip(),
                        row.userAgent()};
                for (int i = 0; i < values.length; i++) {
                    line.createCell(i).setCellValue(values[i] == null ? "" : values[i]);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("生成 XLSX 导出失败", e);
        }
    }
}
