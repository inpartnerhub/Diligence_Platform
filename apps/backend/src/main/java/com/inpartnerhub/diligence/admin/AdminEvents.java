package com.inpartnerhub.diligence.admin;

import java.util.Map;
import java.util.UUID;

import com.inpartnerhub.diligence.security.Role;
import com.inpartnerhub.diligence.shared.audit.AuditableEvent;
import com.inpartnerhub.diligence.shared.audit.RequestMetadata;

/** Domain events published by the admin module. All of them are audited. */
public final class AdminEvents {

    private AdminEvents() {
    }

    public record OrganizationCreated(UUID organizationId, String name, String type, RequestMetadata requestMetadata)
            implements AuditableEvent {

        @Override
        public String auditAction() {
            return "organization.created";
        }

        @Override
        public String auditObjectType() {
            return "organization";
        }

        @Override
        public String auditObjectId() {
            return organizationId.toString();
        }

        @Override
        public Map<String, String> auditDetails() {
            return Map.of("name", name, "type", type);
        }
    }

    public record OrganizationUpdated(UUID organizationId, String name, RequestMetadata requestMetadata)
            implements AuditableEvent {

        @Override
        public String auditAction() {
            return "organization.updated";
        }

        @Override
        public String auditObjectType() {
            return "organization";
        }

        @Override
        public String auditObjectId() {
            return organizationId.toString();
        }

        @Override
        public Map<String, String> auditDetails() {
            return Map.of("name", name);
        }
    }

    /**
     * An organization was set to inactive (#156). Published after its {@link OrganizationUpdated}; the project module
     * ends the project access of the organization's client and target members.
     */
    public record OrganizationDeactivated(UUID organizationId) {
    }

    public record UserInvited(UUID userId, UUID organizationId, Role role, RequestMetadata requestMetadata)
            implements AuditableEvent {

        @Override
        public String auditAction() {
            return "user.invited";
        }

        @Override
        public String auditObjectType() {
            return "user";
        }

        @Override
        public String auditObjectId() {
            return userId.toString();
        }

        @Override
        public Map<String, String> auditDetails() {
            return Map.of("organizationId", String.valueOf(organizationId), "role", role.name());
        }
    }

    public record UserRoleChanged(UUID userId, Role previousRole, Role newRole, RequestMetadata requestMetadata)
            implements AuditableEvent {

        @Override
        public String auditAction() {
            return "user.role-changed";
        }

        @Override
        public String auditObjectType() {
            return "user";
        }

        @Override
        public String auditObjectId() {
            return userId.toString();
        }

        @Override
        public Map<String, String> auditDetails() {
            // previousRole is null for an SSO account that gets its first role (#152).
            return Map.of("previousRole", previousRole == null ? "NONE" : previousRole.name(), "newRole", newRole.name());
        }
    }

    public record UserStatusChanged(UUID userId, boolean enabled, RequestMetadata requestMetadata)
            implements AuditableEvent {

        @Override
        public String auditAction() {
            return enabled ? "user.enabled" : "user.disabled";
        }

        @Override
        public String auditObjectType() {
            return "user";
        }

        @Override
        public String auditObjectId() {
            return userId.toString();
        }
    }

    public record UserLoggedIn(UUID userId, RequestMetadata requestMetadata) implements AuditableEvent {

        @Override
        public String auditAction() {
            return "user.login";
        }

        @Override
        public String auditObjectType() {
            return "user";
        }

        @Override
        public String auditObjectId() {
            return userId.toString();
        }
    }

    /** A Super Admin exported all personal data the platform holds about a user (UU PDP access right, #188). */
    public record PersonalDataExported(UUID subjectId, RequestMetadata requestMetadata) implements AuditableEvent {

        @Override
        public String auditAction() {
            return "pdp.data-exported";
        }

        @Override
        public String auditObjectType() {
            return "user";
        }

        @Override
        public String auditObjectId() {
            return subjectId.toString();
        }
    }

    /** A Super Admin erased or pseudonymised a user's personal data where no legal retention applies (#188). */
    public record PersonalDataErased(UUID subjectId, RequestMetadata requestMetadata) implements AuditableEvent {

        @Override
        public String auditAction() {
            return "pdp.data-erased";
        }

        @Override
        public String auditObjectType() {
            return "user";
        }

        @Override
        public String auditObjectId() {
            return subjectId.toString();
        }
    }
}
