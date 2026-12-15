package com.payrail.reconciliation;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.payrail.auth.AuthInterceptor;
import com.payrail.reconciliation.ReconciliationService.RunView;

@RestController
@RequestMapping("/api/v1/reconciliation")
public class ReconciliationController {

    private final ReconciliationService reconciliation;

    public ReconciliationController(ReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    /** Upload the bank's settlement CSV for a day (multipart field "file"). */
    @PostMapping(path = "/runs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public RunView run(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                       @RequestParam MultipartFile file) throws IOException {
        return reconciliation.run(merchantId, date, file.getOriginalFilename(), file.getInputStream());
    }

    @GetMapping("/runs")
    public List<RunView> list(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId) {
        return reconciliation.list(merchantId);
    }

    @GetMapping("/runs/{id}")
    public RunView get(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId, @PathVariable UUID id) {
        return reconciliation.get(merchantId, id);
    }

    /** Demo helper: a settlement file for the day with a few deliberate problems in it. */
    @GetMapping(path = "/sample-settlement", produces = "text/csv")
    public ResponseEntity<String> sample(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"settlement-" + date + ".csv\"")
                .body(reconciliation.sampleSettlementCsv(merchantId, date));
    }
}
