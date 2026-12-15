package com.example.estimator.collaboration;

import com.example.estimator.collaboration.CollaborationPorts.ActorContext;
import com.example.estimator.collaboration.CollaborationPorts.AuditEvent;
import com.example.estimator.collaboration.CollaborationPorts.AuditLogPort;
import com.example.estimator.collaboration.CollaborationPorts.AuthorizationPolicy;
import com.example.estimator.collaboration.CollaborationPorts.IdentityProvider;
import com.example.estimator.collaboration.CollaborationPorts.Permission;
import com.example.estimator.collaboration.CollaborationPorts.ResourceType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;

/** Local single-user adapters used by the current stateless deployment. */
final class LocalCollaborationAdapters {
    private LocalCollaborationAdapters() {}

    @Component
    static final class LocalIdentityProvider implements IdentityProvider {
        private static final ActorContext LOCAL_ACTOR = new ActorContext(
                "local-user", "local", "本地用户", Set.of("LOCAL_OWNER"));

        @Override
        public ActorContext currentActor() { return LOCAL_ACTOR; }
    }

    @Component
    static final class LocalAuthorizationPolicy implements AuthorizationPolicy {
        @Override
        public void require(ActorContext actor, Permission permission, ResourceType resourceType, String resourceId) {
            if (actor == null || actor.userId() == null || actor.userId().isBlank()) {
                throw new SecurityException("无法识别当前用户");
            }
        }
    }

    @Component
    static final class LocalAuditLog implements AuditLogPort {
        private static final Logger LOGGER = LoggerFactory.getLogger(LocalAuditLog.class);
        private static final int MEMORY_LIMIT = 200;
        private final ConcurrentLinkedDeque<AuditEvent> recent = new ConcurrentLinkedDeque<>();

        @Override
        public void append(AuditEvent event) {
            recent.addFirst(event);
            while (recent.size() > MEMORY_LIMIT) recent.pollLast();
            LOGGER.info("audit action={} actor={} resource={}:{}", event.action(), event.actorId(),
                    event.resourceType(), event.resourceId());
        }

        @Override
        public List<AuditEvent> list(String tenantId, String projectId, int limit) {
            int bounded = Math.max(1, Math.min(limit, MEMORY_LIMIT));
            List<AuditEvent> result = new ArrayList<>();
            for (AuditEvent event : recent) {
                if (!event.tenantId().equals(tenantId)) continue;
                if (projectId != null && !projectId.equals(event.projectId())) continue;
                result.add(event);
                if (result.size() >= bounded) break;
            }
            return List.copyOf(result);
        }
    }
}
