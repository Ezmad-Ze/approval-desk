package dev.approvaldesk;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping(path = "/api/requests", produces = MediaType.APPLICATION_JSON_VALUE)
class RequestController {
    private final RequestStore store;

    RequestController(RequestStore store) {
        this.store = store;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApprovalRequest> create(@Valid @RequestBody NewRequest input, Authentication actor) {
        var request = store.create(input.title().strip(), input.details().strip(), actor.getName());
        return ResponseEntity.created(URI.create("/api/requests/" + request.id())).body(request);
    }

    @GetMapping
    List<ApprovalRequest> list(Authentication actor,
                              @RequestParam(defaultValue = "0") @Min(0) int offset,
                              @RequestParam(defaultValue = "25") @Min(1) @Max(50) int limit) {
        return store.list(requesterScope(actor), offset, limit);
    }

    @GetMapping("/{id}")
    ApprovalRequest get(@PathVariable UUID id, Authentication actor) {
        return store.find(id, requesterScope(actor)).orElseThrow(RequestController::missing);
    }

    @PostMapping(path = "/{id}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    ApprovalRequest decide(@PathVariable UUID id, @Valid @RequestBody Decision input, Authentication actor) {
        return store.decide(id, input.outcome(), actor.getName(), input.note()).orElseGet(() -> {
            if (store.find(id, Optional.empty()).isEmpty()) {
                throw missing();
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Request already has a decision.");
        });
    }

    private static Optional<String> requesterScope(Authentication actor) {
        boolean approver = actor.getAuthorities().stream().anyMatch(role -> role.getAuthority().equals("ROLE_APPROVER"));
        return approver ? Optional.empty() : Optional.of(actor.getName());
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Request not found.");
    }

    record NewRequest(@NotBlank @Size(max = 120) String title,
                      @NotBlank @Size(max = 2000) String details) {}

    record Decision(@NotNull ApprovalRequest.Outcome outcome, @Size(max = 500) String note) {}
}
