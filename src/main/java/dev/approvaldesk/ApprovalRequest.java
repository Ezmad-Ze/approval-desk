package dev.approvaldesk;

import java.time.OffsetDateTime;
import java.util.UUID;

record ApprovalRequest(UUID id, String title, String details, String requestedBy, OffsetDateTime requestedAt,
                       Status status, String decidedBy, OffsetDateTime decidedAt, String decisionNote) {
    enum Status { PENDING, APPROVED, REJECTED }
    enum Outcome { APPROVED, REJECTED }
}
