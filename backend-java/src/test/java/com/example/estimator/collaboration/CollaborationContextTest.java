package com.example.estimator.collaboration;

import com.example.estimator.collaboration.CollaborationPorts.AuditAction;
import com.example.estimator.collaboration.CollaborationPorts.Permission;
import com.example.estimator.collaboration.CollaborationPorts.ResourceType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollaborationContextTest {
    @Test
    void localAdaptersKeepTheCurrentStatelessSingleUserBehaviour() {
        var identity = new LocalCollaborationAdapters.LocalIdentityProvider();
        var authorization = new LocalCollaborationAdapters.LocalAuthorizationPolicy();
        var audit = new LocalCollaborationAdapters.LocalAuditLog();
        var context = new CollaborationContext(identity, authorization, audit);

        assertEquals("local-user", context.currentActor().userId());
        context.require(Permission.GENERATE_REPORT, ResourceType.UPLOAD, "upload-1");
        context.record(AuditAction.REPORT_GENERATED, ResourceType.REPORT, "report-1", "project-1",
                Map.of("template", "standard"));

        var events = audit.list("local", "project-1", 10);
        assertEquals(1, events.size());
        assertEquals("local-user", events.get(0).actorId());
        assertEquals(AuditAction.REPORT_GENERATED, events.get(0).action());
        assertTrue(events.get(0).metadata().containsKey("template"));
    }
}
