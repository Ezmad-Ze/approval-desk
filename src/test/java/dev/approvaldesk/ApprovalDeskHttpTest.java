package dev.approvaldesk;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APPROVAL_DESK_REQUESTER_PASSWORD=fixture-requester-pass",
        "APPROVAL_DESK_APPROVER_PASSWORD=fixture-approver-pass"
})
class ApprovalDeskHttpTest {
    private static final String REQUESTS = "/api/requests";
    private static final String REQUESTER = "requester:fixture-requester-pass";
    private static final String APPROVER = "approver:fixture-approver-pass";
    private static final String NEW = """
            {"title":"Replace meeting room display","details":"Synthetic office request"}
            """;

    @LocalServerPort
    int port;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @Test
    void requesterCreatesAndApproverRecordsAnAttributableDecision() throws Exception {
        String path = create();
        JsonNode pending = json.readTree(send("GET", path, REQUESTER, null).body());
        assertThat(pending.get("status").asText()).isEqualTo("PENDING");
        assertThat(pending.get("requestedBy").asText()).isEqualTo("requester");
        assertThat(pending.get("requestedAt").asText()).isNotBlank();
        assertThat(pending.get("decidedAt").isNull()).isTrue();

        var result = send("POST", path + "/decision", APPROVER, """
                {"outcome":"APPROVED","note":"Approved for the next office refresh"}
                """);
        assertThat(result.statusCode()).isEqualTo(200);
        JsonNode decision = json.readTree(result.body());
        assertThat(decision.get("status").asText()).isEqualTo("APPROVED");
        assertThat(decision.get("decidedBy").asText()).isEqualTo("approver");
        assertThat(decision.get("decidedAt").asText()).isNotBlank();
        assertThat(decision.get("decisionNote").asText()).isEqualTo("Approved for the next office refresh");
        assertThat(json.readTree(send("GET", path, REQUESTER, null).body())).isEqualTo(decision);
    }

    @Test
    void missingAndInvalidCredentialsCannotReadRequests() throws Exception {
        String path = create();
        for (var result : List.of(send("GET", path, null, null), send("GET", REQUESTS, "requester:wrong", null))) {
            assertThat(result.statusCode()).isEqualTo(401);
            assertThat(result.body()).doesNotContain("Synthetic office request", "fixture-requester-pass");
            assertThat(result.headers().firstValue("Set-Cookie")).isEmpty();
        }
    }

    @Test
    void rolesCannotPerformEachOthersWrites() throws Exception {
        String path = create();
        assertThat(send("POST", REQUESTS, APPROVER, NEW).statusCode()).isEqualTo(403);
        assertThat(send("POST", path + "/decision", REQUESTER, "{\"outcome\":\"REJECTED\"}").statusCode())
                .isEqualTo(403);
        assertThat(json.readTree(send("GET", path, APPROVER, null).body()).get("status").asText())
                .isEqualTo("PENDING");
    }

    @Test
    void requesterCannotReadARequestOwnedByADifferentPrincipal() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO approval_requests (id, title, details, requested_by)
                VALUES (:id, 'Private title', 'Private details', 'other-fixture-requester')
                """).param("id", id).update();
        String path = REQUESTS + "/" + id;
        var lookup = send("GET", path, REQUESTER, null);
        assertThat(lookup.statusCode()).isEqualTo(404);
        assertThat(lookup.body()).doesNotContain("Private details");
        var list = send("GET", REQUESTS, REQUESTER, null);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).doesNotContain(id.toString(), "Private details");
        assertThat(send("GET", path, APPROVER, null).statusCode()).isEqualTo(200);
    }

    @Test
    void invalidInputDoesNotPersistOrChangeARequest() throws Exception {
        long before = countRequests();
        for (String body : List.of("{invalid", "{\"title\":\"  \",\"details\":\"x\"}", """
                {"title":"Fake owner","details":"Synthetic","requestedBy":"approver"}
                """, "{\"title\":\"" + "x".repeat(121) + "\",\"details\":\"test\"}")) {
            var result = send("POST", REQUESTS, REQUESTER, body);
            assertThat(result.statusCode()).isEqualTo(400);
            assertThat(result.body()).doesNotContain("stackTrace", "fixture-requester-pass");
        }
        assertThat(countRequests()).isEqualTo(before);

        String path = create();
        assertThat(send("POST", path + "/decision", APPROVER, "{\"outcome\":\"PENDING\"}").statusCode())
                .isEqualTo(400);
        assertThat(send("POST", path + "/decision", APPROVER, "{\"outcome\":0}").statusCode()).isEqualTo(400);
        assertThat(json.readTree(send("GET", path, REQUESTER, null).body()).get("status").asText())
                .isEqualTo("PENDING");
    }

    @Test
    void jsonIsRequiredForWritesAndPaginationIsBounded() throws Exception {
        var plainText = builder(REQUESTS, REQUESTER).header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(NEW)).build();
        assertThat(http.send(plainText, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(415);
        create();
        assertThat(json.readTree(send("GET", REQUESTS + "?limit=1", REQUESTER, null).body()).size()).isEqualTo(1);
        assertThat(send("GET", REQUESTS + "?limit=51", REQUESTER, null).statusCode()).isEqualTo(400);
        assertThat(send("GET", REQUESTS + "?offset=-1", REQUESTER, null).statusCode()).isEqualTo(400);
        assertThat(send("POST", REQUESTS + "/" + UUID.randomUUID() + "/decision", APPROVER,
                "{\"outcome\":\"REJECTED\"}").statusCode()).isEqualTo(404);
    }

    @Test
    void concurrentOpposingDecisionsPersistExactlyOneWinner() throws Exception {
        String path = create();
        String endpoint = path + "/decision";
        var approve = http.sendAsync(request("POST", endpoint, APPROVER,
                "{\"outcome\":\"APPROVED\",\"note\":\"approve attempt\"}"), HttpResponse.BodyHandlers.ofString());
        var reject = http.sendAsync(request("POST", endpoint, APPROVER,
                "{\"outcome\":\"REJECTED\",\"note\":\"reject attempt\"}"), HttpResponse.BodyHandlers.ofString());
        var approved = approve.get(10, TimeUnit.SECONDS);
        var rejected = reject.get(10, TimeUnit.SECONDS);
        assertThat(List.of(approved.statusCode(), rejected.statusCode())).containsExactlyInAnyOrder(200, 409);
        var winner = approved.statusCode() == 200 ? approved : rejected;
        JsonNode committed = json.readTree(winner.body());
        assertThat(committed.get("status").asText())
                .isEqualTo(approved.statusCode() == 200 ? "APPROVED" : "REJECTED");
        assertThat(committed.get("decisionNote").asText())
                .isEqualTo(approved.statusCode() == 200 ? "approve attempt" : "reject attempt");
        assertThat(send("POST", endpoint, APPROVER, "{\"outcome\":\"APPROVED\"}").statusCode()).isEqualTo(409);
        assertThat(json.readTree(send("GET", path, APPROVER, null).body())).isEqualTo(committed);
    }

    private long countRequests() {
        return jdbc.sql("SELECT count(*) FROM approval_requests").query(Long.class).single();
    }

    private String create() throws Exception {
        var result = send("POST", REQUESTS, REQUESTER, NEW);
        assertThat(result.statusCode()).isEqualTo(201);
        return result.headers().firstValue("Location").orElseThrow();
    }

    private HttpResponse<String> send(String method, String path, String credentials, String body) throws Exception {
        return http.send(request(method, path, credentials, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, String credentials, String body) {
        var builder = builder(path, credentials);
        if (body == null) {
            return builder.method(method, HttpRequest.BodyPublishers.noBody()).build();
        }
        return builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpRequest.Builder builder(String path, String credentials) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (credentials != null) {
            builder.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        return builder;
    }
}
