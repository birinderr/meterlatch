package com.meterlatch.workspace;

import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.identity.OperatorPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

/**
 * The only place that decides who may touch a workspace or project. Someone else's workspace
 * answers 404, exactly like one that does not exist, so IDs cannot be probed.
 */
@Component
public class WorkspaceAccess {

    private final WorkspaceRepository workspaceRepository;
    private final ProjectRepository projectRepository;
    private final Clock clock;

    public WorkspaceAccess(
            WorkspaceRepository workspaceRepository,
            ProjectRepository projectRepository,
            Clock clock
    ) {
        this.workspaceRepository = workspaceRepository;
        this.projectRepository = projectRepository;
        this.clock = clock;
    }

    public WorkspaceRepository.WorkspaceView requireMember(OperatorPrincipal operator, UUID workspaceId) {
        return workspaceRepository.findForUser(workspaceId, operator.userId(), clock.instant())
                .orElseThrow(() -> ApiException.notFound("Workspace was not found"));
    }

    public WorkspaceRepository.WorkspaceView requireOwner(OperatorPrincipal operator, UUID workspaceId) {
        WorkspaceRepository.WorkspaceView workspace = requireMember(operator, workspaceId);
        if (workspace.role() != Role.OWNER) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    ErrorCodes.FORBIDDEN,
                    "Only an owner can change this workspace"
            );
        }
        return workspace;
    }

    public ProjectScope forReading(OperatorPrincipal operator, UUID workspaceId, UUID projectId) {
        requireMember(operator, workspaceId);
        projectRepository.find(workspaceId, projectId).orElseThrow(WorkspaceAccess::projectNotFound);
        return new ProjectScope(workspaceId, projectId, operator.userId());
    }

    /**
     * Locks the project until the caller's transaction ends. Configuration changes are rare, so one
     * at a time per project keeps caps and cross-table rules simple. Metering never takes this lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProjectScope forChange(OperatorPrincipal operator, UUID workspaceId, UUID projectId) {
        requireOwner(operator, workspaceId);
        ProjectRepository.ProjectView project = projectRepository.lock(workspaceId, projectId)
                .orElseThrow(WorkspaceAccess::projectNotFound);
        if (!project.active()) {
            throw ApiException.conflict(ErrorCodes.PROJECT_ARCHIVED, "This project is archived");
        }
        return new ProjectScope(workspaceId, projectId, operator.userId());
    }

    private static ApiException projectNotFound() {
        return ApiException.notFound("Project was not found");
    }
}
