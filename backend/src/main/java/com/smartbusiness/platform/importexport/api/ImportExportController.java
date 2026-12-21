package com.smartbusiness.platform.importexport.api;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.smartbusiness.platform.budget.application.BudgetApplicationService;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.importexport.ExportService;
import com.smartbusiness.platform.importexport.ImportModels.Job;
import com.smartbusiness.platform.importexport.ImportModels.Preview;
import com.smartbusiness.platform.importexport.ImportBusinessCopy;
import com.smartbusiness.platform.importexport.ImportService;
import com.smartbusiness.platform.importexport.ImportTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** HTTP surface for versioned templates, staged import jobs, previews, errors, and scope-aware exports. */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public final class ImportExportController {
    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final ImportService imports;
    private final ExportService exports;
    private final AuthorizationGuard guard;

    public ImportExportController(ImportService imports, ExportService exports, AuthorizationGuard guard) {
        this.imports = imports;
        this.exports = exports;
        this.guard = guard;
    }

    @PostMapping(path = "/import-jobs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Job upload(@RequestParam ImportTemplate.Module module, @RequestParam int year, @RequestPart("file") MultipartFile file) {
        return imports.upload(module, year, file);
    }

    @PostMapping("/import-jobs/{id}/validate")
    public Job validate(@PathVariable UUID id) {
        return imports.validate(id);
    }

    @PostMapping("/import-jobs/{id}/confirm")
    public Job confirm(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key) {
        return imports.confirm(id, key);
    }

    @GetMapping("/import-jobs/{id}")
    public Job job(@PathVariable UUID id) {
        return imports.get(id);
    }

    @GetMapping("/import-jobs/{id}/preview")
    public Preview preview(@PathVariable UUID id) {
        return imports.preview(id);
    }

    @GetMapping(path = "/import-jobs/{id}/errors", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<byte[]> errors(@PathVariable UUID id) {
        Job job = imports.get(id);
        StringBuilder csv = new StringBuilder("\uFEFF行号,字段,问题说明\n");
        for (var error : job.errors()) csv.append(error.rowNumber()).append(',')
                .append(csv(ImportBusinessCopy.fieldLabel(error.columnName()))).append(',')
                .append(csv(ImportBusinessCopy.message(error))).append('\n');
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment("import-errors-" + id + ".csv"))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 当前模板即中文表头的录入模板，填完可直接导回；需要旧的英文字段名工作簿时显式传 {@code version=2|3}。
     */
    @GetMapping(path = "/import-export/templates/{module}", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<StreamingResponseBody> template(
            @PathVariable ImportTemplate.Module module,
            @RequestParam(required = false) Integer version,
            @RequestParam(required = false) Integer year) {
        guard.requirePermission(viewPermission(module));
        if (version == null) {
            String filename = module == ImportTemplate.Module.BUDGET ? "年度预算表-模板.xlsx" : "合同履约表-模板.xlsx";
            return xlsx(exports.businessTemplate(module, year == null ? java.time.Year.now().getValue() : year), filename);
        }
        ImportTemplate selected = selected(module, version);
        return xlsx(exports.template(module, version), module.name().toLowerCase() + "-import-template-v" + selected.version() + ".xlsx");
    }

    @GetMapping(path = "/import-export/budget-years/{year}/export", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<StreamingResponseBody> exportBudget(
            @PathVariable int year,
            @RequestParam(required = false) Integer version) {
        guard.requirePermission(BudgetApplicationService.BUDGET_VIEW);
        ImportTemplate selected = selected(ImportTemplate.Module.BUDGET, version);
        return xlsx(exports.exportBudget(year, version), "budget-" + year + "-v" + selected.version() + ".xlsx");
    }

    @GetMapping(path = "/import-export/contract-years/{year}/export", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<StreamingResponseBody> exportContracts(
            @PathVariable int year,
            @RequestParam(required = false) Integer version) {
        guard.requirePermission(ContractApplicationService.CONTRACT_VIEW);
        ImportTemplate selected = selected(ImportTemplate.Module.CONTRACT, version);
        return xlsx(exports.exportContracts(year, version), "contracts-" + year + "-v" + selected.version() + ".xlsx");
    }

    @GetMapping(path = "/business-exports/budget-years/{year}", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<StreamingResponseBody> exportBusinessBudget(@PathVariable int year) {
        guard.requirePermission(BudgetApplicationService.BUDGET_VIEW);
        return xlsx(exports.exportBusinessBudget(year), "年度预算表-" + year + ".xlsx");
    }

    @GetMapping(path = "/business-exports/contract-years/{year}", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<StreamingResponseBody> exportBusinessContracts(@PathVariable int year) {
        guard.requirePermission(ContractApplicationService.CONTRACT_VIEW);
        return xlsx(exports.exportBusinessContracts(year), "合同履约表-" + year + ".xlsx");
    }

    private static ResponseEntity<StreamingResponseBody> xlsx(ExportService.ExportFile file, String filename) {
        return ResponseEntity.ok().contentType(XLSX).header(HttpHeaders.CONTENT_DISPOSITION, attachment(filename)).body(file::writeTo);
    }

    private static String viewPermission(ImportTemplate.Module module) {
        return module == ImportTemplate.Module.BUDGET ? BudgetApplicationService.BUDGET_VIEW : ContractApplicationService.CONTRACT_VIEW;
    }

    private static ImportTemplate selected(ImportTemplate.Module module, Integer version) {
        try {
            return ImportTemplate.forDownload(module, version);
        } catch (IllegalArgumentException exception) {
            throw new com.smartbusiness.platform.common.api.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "IMPORT_TEMPLATE_VERSION_UNSUPPORTED");
        }
    }

    /**
     * RFC 6266 attachment header. Spring's charset-aware builder emits an {@code =?UTF-8?Q?} encoded
     * word, which browsers save verbatim and nginx can reject as an invalid header, so the UTF-8 name
     * is percent-encoded here and an ASCII fallback is offered for older clients.
     */
    private static String attachment(String filename) {
        String ascii = filename.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "'");
        String encoded = java.net.URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    private static String csv(String value) {
        if (value == null) return "";
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}
