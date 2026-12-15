package com.marketplace.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Manages workforce access under the configured owner's session. */
@RestController
@RequestMapping("/api/admin/staff")
public class StaffController {
    private final StaffMapper staff;
    private final PasswordEncoder passwords;
    private final String owner;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;

    /** Reuses the application password encoder for stored staff credentials. */
    public StaffController(StaffMapper staff, PasswordEncoder passwords,
                           FindByIndexNameSessionRepository<? extends Session> sessions,
                           @Value("${marketplace.admin.username:admin}") String owner) {
        this.staff = staff;
        this.passwords = passwords;
        this.owner = owner;
        this.sessions = sessions;
    }

    /** Lists employee accounts without sensitive credentials. */
    @GetMapping
    public List<StaffMapper.Account> list() {
        return staff.list();
    }

    /** Provisions one employee with a fixed workstation role. */
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void create(@Valid @RequestBody NewStaff request) {
        String username = request.username().toLowerCase(Locale.ROOT);
        if (username.equalsIgnoreCase(owner) || staff.insert(username, request.displayName().strip(),
                passwords.encode(request.password()), request.role().name()) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This username is already in use.");
        }
    }

    /** Changes access for new logins and already authenticated requests. */
    @PutMapping("/{id}/enabled")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setEnabled(@PathVariable @Positive long id, @Valid @RequestBody Enabled request) {
        if (staff.setEnabled(id, request.enabled()) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Staff account not found.");
        }
        if (!request.enabled()) {
            var username = staff.username(id);
            for (String sessionId : sessions.findByPrincipalName(username).keySet()) {
                sessions.deleteById(sessionId);
            }
        }
    }

    /** Staff roles available for employee provisioning. */
    public enum Role { CATALOG, ORDERS, DRIVER }

    /** Carries validated details for a new workforce account. */
    public record NewStaff(@NotBlank @Pattern(regexp = "[a-zA-Z0-9._-]{3,60}") String username,
                           @NotBlank @Size(max = 100) String displayName,
                           @NotBlank @Size(min = 10, max = 128) String password,
                           @NotNull Role role) { }

    /** Requests the intended access state. */
    public record Enabled(@NotNull Boolean enabled) { }
}
