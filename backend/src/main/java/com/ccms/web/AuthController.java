package com.ccms.web;

import com.ccms.security.CcmsPrincipal;
import com.ccms.service.AuthService;
import com.ccms.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService authService;
    private final UserService userService;

    public AuthController(AuthService authService, UserService userService) {
        this.authService = authService;
        this.userService = userService;
    }

    @PostMapping("/login")
    public ApiDtos.AuthTokenResponse login(@Valid @RequestBody ApiDtos.LoginRequest req) {
        return authService.login(req);
    }

    @PostMapping("/refresh")
    public ApiDtos.RefreshResponse refresh(@Valid @RequestBody ApiDtos.RefreshRequest req) {
        return authService.refresh(req.refreshToken());
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(@RequestBody(required = false) ApiDtos.RefreshRequest req) {
        if (req != null && req.refreshToken() != null) {
            authService.logout(req.refreshToken());
        }
        return ResponseEntity.ok(Map.of("status", "LOGGED_OUT"));
    }

    @PostMapping("/change-password")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER','EMPLOYEE')")
    public ResponseEntity<Map<String, String>> changePassword(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.ChangePasswordRequest req
    ) {
        userService.changePassword(principal.id(), req);
        return ResponseEntity.ok(Map.of("status", "PASSWORD_UPDATED"));
    }
}
