package com.meterlatch.catalog;

import com.meterlatch.catalog.MeterRepository.MeterView;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.OperatorPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/meters")
public class MeterController {

    static final String KEY_PATTERN = "[a-z][a-z0-9_]{1,62}";
    static final String KEY_MESSAGE =
            "must be 2 to 63 lowercase letters, digits or underscores, starting with a letter";
    static final String NOT_BLANK_PATTERN = ".*\\S.*";

    private final MeterService meterService;

    public MeterController(MeterService meterService) {
        this.meterService = meterService;
    }

    @GetMapping
    public PageResponse<MeterView> list(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return meterService.list(operator, workspaceId, projectId, new Paging(page, size));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MeterView create(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody MeterRequest request
    ) {
        return meterService.create(
                operator, workspaceId, projectId, request.key(), request.displayName(), request.unitLabel());
    }

    @GetMapping("/{meterId}")
    public MeterView get(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID meterId
    ) {
        return meterService.get(operator, workspaceId, projectId, meterId);
    }

    @PatchMapping("/{meterId}")
    public MeterView update(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID meterId,
            @Valid @RequestBody MeterUpdate request
    ) {
        return meterService.update(operator, workspaceId, projectId, meterId,
                request.displayName(), request.unitLabel(), request.archived());
    }

    public record MeterRequest(
            @NotNull @Pattern(regexp = KEY_PATTERN, message = KEY_MESSAGE) String key,
            @NotBlank @Size(max = 80) String displayName,
            @NotBlank @Size(max = 40) String unitLabel
    ) {
    }

    /** The key is permanent, so it is not here. Omitted fields stay as they are. */
    public record MeterUpdate(
            @Size(max = 80) @Pattern(regexp = NOT_BLANK_PATTERN, message = "must not be blank") String displayName,
            @Size(max = 40) @Pattern(regexp = NOT_BLANK_PATTERN, message = "must not be blank") String unitLabel,
            Boolean archived
    ) {
    }
}
