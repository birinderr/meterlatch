package com.meterlatch.workspace;

import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.workspace.ProjectRepository.ProjectView;
import com.meterlatch.workspace.WorkspaceRepository.WorkspaceView;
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

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v2/workspaces")
public class WorkspaceController {

    private final WorkspaceService workspaceService;
    private final WorkspaceAccess access;

    public WorkspaceController(WorkspaceService workspaceService, WorkspaceAccess access) {
        this.workspaceService = workspaceService;
        this.access = access;
    }

    @GetMapping
    public List<WorkspaceView> list(@AuthenticationPrincipal OperatorPrincipal operator) {
        return workspaceService.list(operator);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkspaceView create(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @Valid @RequestBody WorkspaceRequest request
    ) {
        return workspaceService.create(operator, request.name());
    }

    @GetMapping("/{workspaceId}")
    public WorkspaceView get(@AuthenticationPrincipal OperatorPrincipal operator, @PathVariable UUID workspaceId) {
        return access.requireMember(operator, workspaceId);
    }

    @PatchMapping("/{workspaceId}")
    public WorkspaceView rename(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @Valid @RequestBody WorkspaceRequest request
    ) {
        return workspaceService.rename(operator, workspaceId, request.name());
    }

    @GetMapping("/{workspaceId}/projects")
    public PageResponse<ProjectView> projects(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return workspaceService.listProjects(operator, workspaceId, new Paging(page, size));
    }

    @PostMapping("/{workspaceId}/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectView createProject(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @Valid @RequestBody ProjectRequest request
    ) {
        return workspaceService.createProject(operator, workspaceId, request.slug(), request.name());
    }

    @GetMapping("/{workspaceId}/projects/{projectId}")
    public ProjectView project(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        return workspaceService.getProject(operator, workspaceId, projectId);
    }

    @PatchMapping("/{workspaceId}/projects/{projectId}")
    public ProjectView updateProject(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody ProjectUpdate request
    ) {
        return workspaceService.updateProject(operator, workspaceId, projectId, request.name(), request.archived());
    }

    public record WorkspaceRequest(@NotBlank @Size(max = 80) String name) {
    }

    public record ProjectRequest(
            @NotNull @Pattern(
                    regexp = "[a-z][a-z0-9-]{1,62}",
                    message = "must be 2 to 63 lowercase letters, digits or dashes, starting with a letter"
            ) String slug,
            @NotBlank @Size(max = 80) String name
    ) {
    }

    /** Omitted fields stay as they are. */
    public record ProjectUpdate(
            @Size(min = 1, max = 80) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String name,
            Boolean archived
    ) {
    }
}
