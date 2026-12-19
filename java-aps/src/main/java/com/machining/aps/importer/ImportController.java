package com.machining.aps.importer;

import com.machining.aps.importer.ImportDtos.BatchDetail;
import com.machining.aps.importer.ImportDtos.CommitResponse;
import com.machining.aps.importer.ImportDtos.MappingView;
import com.machining.aps.importer.ImportDtos.PreviewResponse;
import com.machining.aps.importer.ImportDtos.SaveMappingRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/imports")
@PreAuthorize("hasAuthority('PERM_import:manage') and @lineAccess.allLines(principal)")
public class ImportController {
    private static final byte[] UTF8_BOM = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private final ImportService importService;
    private final ImportCommitService commitService;

    public ImportController(ImportService importService, ImportCommitService commitService) {
        this.importService = importService;
        this.commitService = commitService;
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PreviewResponse preview(
            @RequestParam("file") MultipartFile file,
            @RequestParam("importType") String importType,
            @RequestParam(value = "mappingJson", required = false) String mappingJson
    ) {
        return importService.preview(file, importType, mappingJson);
    }

    @GetMapping("/{id}")
    public BatchDetail get(
            @PathVariable long id,
            @RequestParam(value = "errorsOnly", defaultValue = "false") boolean errorsOnly,
            @RequestParam(value = "limit", defaultValue = "200") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset
    ) {
        return importService.get(id, errorsOnly, limit, offset);
    }

    @GetMapping("/{id}/errors.csv")
    public ResponseEntity<byte[]> errorsCsv(@PathVariable long id) {
        ImportService.ErrorFile file = importService.errorsCsv(id);
        return csvResponse(file.filename(), file.csv());
    }

    @PostMapping("/{id}/commit")
    public CommitResponse commit(@PathVariable long id) {
        return commitService.commit(id);
    }

    @GetMapping("/templates/{type}")
    public ResponseEntity<byte[]> template(@PathVariable String type) {
        ImportType importType = ImportType.parse(type);
        String filename = "import-template-" + importType.name().toLowerCase() + ".csv";
        return csvResponse(filename, importService.templateCsv(importType));
    }

    @GetMapping("/mappings")
    public List<MappingView> mappings(@RequestParam(value = "type", required = false) String type) {
        return importService.mappings(type);
    }

    @PostMapping("/mappings")
    public MappingView saveMapping(@Valid @RequestBody SaveMappingRequest request) {
        return importService.saveMapping(request);
    }

    private ResponseEntity<byte[]> csvResponse(String filename, String csv) {
        byte[] body = csv.getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[UTF8_BOM.length + body.length];
        System.arraycopy(UTF8_BOM, 0, withBom, 0, UTF8_BOM.length);
        System.arraycopy(body, 0, withBom, UTF8_BOM.length, body.length);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(withBom);
    }
}
