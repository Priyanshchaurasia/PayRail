package com.payrail.simulation;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/api/v1/simulations")
public class SimulationController {

    public record StartRequest(
            @Min(10) @Max(2000) Integer payments,
            @Min(1) @Max(64) Integer concurrency,
            @DecimalMin("0") @DecimalMax("1") Double duplicateRate,
            @DecimalMin("0") @DecimalMax("1") Double declineRate,
            @DecimalMin("0") @DecimalMax("1") Double refundRate) {

        SimulationJob.Settings toSettings() {
            return new SimulationJob.Settings(
                    payments == null ? 300 : payments,
                    concurrency == null ? 16 : concurrency,
                    duplicateRate == null ? 0.3 : duplicateRate,
                    declineRate == null ? 0.1 : declineRate,
                    refundRate == null ? 0.2 : refundRate);
        }
    }

    private final SimulationService simulations;

    public SimulationController(SimulationService simulations) {
        this.simulations = simulations;
    }

    /** Starts a load test in the background; poll GET /simulations/{id} for progress and results. */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SimulationJob.SimulationView start(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                              @Valid @RequestBody StartRequest req) {
        return simulations.start(merchantId, req.toSettings());
    }

    @GetMapping("/{id}")
    public SimulationJob.SimulationView get(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                            @PathVariable UUID id) {
        return simulations.get(merchantId, id);
    }
}
