package com.machining.aps.order;

import com.machining.aps.order.OrderImportDtos.ImportResult;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/orders")
public class OrderImportController {
    private final OrderImportService importService;

    public OrderImportController(OrderImportService importService) {
        this.importService = importService;
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('PERM_order:edit')")
    public ImportResult importOrders(@RequestParam("file") MultipartFile file) {
        return importService.importOrders(file);
    }

    @GetMapping("/import/template")
    @PreAuthorize("hasAuthority('PERM_order:edit')")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"orders-import-template.xlsx\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(importService.template());
    }
}
