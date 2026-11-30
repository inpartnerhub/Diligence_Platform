package com.inpartnerhub.diligence.admin.internal;

import java.util.Map;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Data-subject requests (UU PDP, #188): export or erase the personal data of a user. Super Admin only, and the service
 * additionally requires a recent MFA sign-in (step-up).
 */
@RestController
@RequestMapping(AdminApiPaths.ADMIN + "/users/{id}")
@PreAuthorize("hasRole('SUPER_ADMIN')")
@Tag(name = "Administration")
class DataSubjectRequestController {

    private final DataSubjectRequestService service;

    DataSubjectRequestController(DataSubjectRequestService service) {
        this.service = service;
    }

    @GetMapping("/personal-data")
    @Operation(summary = "Export all personal data the platform holds about a user (UU PDP access right) — #188")
    Map<String, Object> export(@PathVariable UUID id) {
        return service.export(id);
    }

    @PostMapping("/erasure")
    @Operation(summary = "Erase or pseudonymise a user's personal data where no legal retention applies (UU PDP) — #188")
    Map<String, Integer> erase(@PathVariable UUID id) {
        return service.erase(id);
    }
}
