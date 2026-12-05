package dev.approvaldesk;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class RequestStore {
    private static final String COLUMNS =
            "id, title, details, requested_by, requested_at, status, decided_by, decided_at, decision_note";
    private static final RowMapper<ApprovalRequest> MAP = (row, index) -> new ApprovalRequest(
            row.getObject("id", UUID.class), row.getString("title"), row.getString("details"),
            row.getString("requested_by"), row.getObject("requested_at", OffsetDateTime.class),
            ApprovalRequest.Status.valueOf(row.getString("status")), row.getString("decided_by"),
            row.getObject("decided_at", OffsetDateTime.class), row.getString("decision_note"));

    private final JdbcClient jdbc;

    RequestStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    ApprovalRequest create(String title, String details, String requester) {
        return jdbc.sql("""
                INSERT INTO approval_requests (id, title, details, requested_by)
                VALUES (:id, :title, :details, :requester)
                RETURNING %s
                """.formatted(COLUMNS))
                .param("id", UUID.randomUUID())
                .param("title", title)
                .param("details", details)
                .param("requester", requester)
                .query(MAP).single();
    }

    List<ApprovalRequest> list(Optional<String> requester, int offset, int limit) {
        return visible("""
                SELECT %s FROM approval_requests
                """.formatted(COLUMNS), requester, """
                 ORDER BY requested_at DESC, id DESC LIMIT :limit OFFSET :offset
                """).param("limit", limit).param("offset", offset).query(MAP).list();
    }

    Optional<ApprovalRequest> find(UUID id, Optional<String> requester) {
        return visible("SELECT " + COLUMNS + " FROM approval_requests", requester, " AND id = :id")
                .param("id", id).query(MAP).optional();
    }

    Optional<ApprovalRequest> decide(UUID id, ApprovalRequest.Outcome outcome, String approver, String note) {
        return jdbc.sql("""
                UPDATE approval_requests
                SET status = :outcome, decided_by = :approver, decided_at = now(), decision_note = :note
                WHERE id = :id AND status = 'PENDING'
                RETURNING %s
                """.formatted(COLUMNS))
                .param("outcome", outcome.name())
                .param("approver", approver)
                .param("note", note, java.sql.Types.VARCHAR)
                .param("id", id)
                .query(MAP).optional();
    }

    private JdbcClient.StatementSpec visible(String select, Optional<String> requester, String suffix) {
        if (requester.isPresent()) {
            return jdbc.sql(select + " WHERE requested_by = :requester " + suffix)
                    .param("requester", requester.get());
        }
        return jdbc.sql(select + " WHERE true " + suffix);
    }
}
