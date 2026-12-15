package com.example.estimator.collaboration;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Extension contracts for multi-user collaboration. The current deployment uses local adapters;
 * a future Spring Security, SQLite or PostgreSQL adapter can implement these ports without changing
 * the estimation and report-generation domain.
 */
public final class CollaborationPorts {
    private CollaborationPorts() {}

    public enum Permission { VIEW, EDIT, GENERATE_REPORT, MANAGE_MEMBERS, DELETE }
    public enum ProjectRole { OWNER, ADMIN, EDITOR, VIEWER }
    public enum ResourceType { PROJECT, PROJECT_VERSION, UPLOAD, REPORT }
    public enum AuditAction {
        UPLOAD_ACCEPTED, FEATURES_EXTRACTED, ESTIMATE_CALCULATED, REPORT_GENERATED, UPLOAD_DELETED,
        PROJECT_CREATED, PROJECT_UPDATED, PROJECT_DELETED, MEMBER_CHANGED
    }

    public record ActorContext(String userId, String tenantId, String displayName, Set<String> roles) {}

    public record Project(String id, String tenantId, String name, String ownerId, String status,
                          Instant createdAt, Instant updatedAt) {}

    public record ProjectVersion(String id, String projectId, int versionNumber, String createdBy,
                                 Instant createdAt, String uploadId, String templateId,
                                 Map<String, Object> parametersSnapshot, Map<String, Object> resultSnapshot) {}

    public record ProjectMember(String projectId, String userId, ProjectRole role, String addedBy, Instant createdAt) {}

    public record FileRecord(String id, String tenantId, String projectId, String originalName,
                             String storagePath, String sha256, long sizeBytes, String contentType,
                             String uploadedBy, Instant createdAt, Instant expiresAt) {}

    public record AuditEvent(UUID id, String tenantId, String actorId, AuditAction action,
                             ResourceType resourceType, String resourceId, String projectId,
                             Map<String, Object> metadata, Instant occurredAt) {}

    public record PageResult<T>(List<T> content, long total) {}

    public interface IdentityProvider {
        ActorContext currentActor();
    }

    public interface AuthorizationPolicy {
        void require(ActorContext actor, Permission permission, ResourceType resourceType, String resourceId);
    }

    public interface ProjectRepository {
        Project save(Project project);
        Optional<Project> findById(String tenantId, String projectId);
        PageResult<Project> list(String tenantId, int offset, int limit);
        boolean delete(String tenantId, String projectId);
    }

    public interface ProjectVersionRepository {
        ProjectVersion save(ProjectVersion version);
        Optional<ProjectVersion> findById(String projectId, String versionId);
        List<ProjectVersion> listByProject(String projectId);
    }

    public interface ProjectMemberRepository {
        ProjectMember save(ProjectMember member);
        Optional<ProjectMember> find(String projectId, String userId);
        List<ProjectMember> listByProject(String projectId);
        boolean remove(String projectId, String userId);
    }

    public interface FileRecordRepository {
        FileRecord save(FileRecord record);
        Optional<FileRecord> findById(String tenantId, String fileId);
        List<FileRecord> listByProject(String tenantId, String projectId);
        boolean delete(String tenantId, String fileId);
    }

    public interface AuditLogPort {
        void append(AuditEvent event);
        List<AuditEvent> list(String tenantId, String projectId, int limit);
    }
}
