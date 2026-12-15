package com.example.estimator.collaboration;

import com.example.estimator.collaboration.CollaborationPorts.ActorContext;
import com.example.estimator.collaboration.CollaborationPorts.AuditAction;
import com.example.estimator.collaboration.CollaborationPorts.AuditEvent;
import com.example.estimator.collaboration.CollaborationPorts.AuditLogPort;
import com.example.estimator.collaboration.CollaborationPorts.AuthorizationPolicy;
import com.example.estimator.collaboration.CollaborationPorts.IdentityProvider;
import com.example.estimator.collaboration.CollaborationPorts.Permission;
import com.example.estimator.collaboration.CollaborationPorts.ResourceType;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Application-facing boundary used by business services; adapters can be replaced independently. */
@Service
public class CollaborationContext {
    private final IdentityProvider identityProvider;
    private final AuthorizationPolicy authorizationPolicy;
    private final AuditLogPort auditLog;

    public CollaborationContext(IdentityProvider identityProvider, AuthorizationPolicy authorizationPolicy,
                                AuditLogPort auditLog) {
        this.identityProvider = identityProvider;
        this.authorizationPolicy = authorizationPolicy;
        this.auditLog = auditLog;
    }

    public ActorContext currentActor() { return identityProvider.currentActor(); }

    public void require(Permission permission, ResourceType resourceType, String resourceId) {
        authorizationPolicy.require(currentActor(), permission, resourceType, resourceId);
    }

    public void record(AuditAction action, ResourceType resourceType, String resourceId,
                       String projectId, Map<String, Object> metadata) {
        ActorContext actor = currentActor();
        Map<String, Object> safeMetadata = metadata == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(metadata));
        auditLog.append(new AuditEvent(UUID.randomUUID(), actor.tenantId(), actor.userId(), action,
                resourceType, resourceId, projectId, safeMetadata, Instant.now()));
    }
}
