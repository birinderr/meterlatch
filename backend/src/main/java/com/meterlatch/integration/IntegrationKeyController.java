package com.meterlatch.integration;

import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.integration.IntegrationKeyRepository.KeyScope;
import com.meterlatch.integration.IntegrationKeyRepository.KeyView;
import com.meterlatch.integration.IntegrationKeyService.CreatedKey;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/keys")
public class IntegrationKeyController {

    private final IntegrationKeyService keyService;

    public IntegrationKeyController(IntegrationKeyService keyService) {
        this.keyService = keyService;
    }

    @GetMapping
    public PageResponse<KeyView> list(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return keyService.list(operator, workspaceId, projectId, new Paging(page, size));
    }

    @PostMapping
    public ResponseEntity<CreatedKey> create(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody KeyRequest request
    ) {
        CreatedKey created = keyService.create(
                operator, workspaceId, projectId, request.label(), request.scopes(), request.expiresInDays());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(created);
    }

    @PostMapping("/{keyId}/revoke")
    public KeyView revoke(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID keyId
    ) {
        return keyService.revoke(operator, workspaceId, projectId, keyId);
    }

    /** Without {@code expiresInDays} the key lasts until it is revoked. */
    public record KeyRequest(
            @NotBlank @Size(max = 80) String label,
            @NotEmpty Set<@NotNull KeyScope> scopes,
            @Min(1) @Max(365) Integer expiresInDays
    ) {
    }
}
