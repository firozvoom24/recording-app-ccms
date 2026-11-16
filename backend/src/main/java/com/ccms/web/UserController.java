package com.ccms.web;

import com.ccms.security.CcmsPrincipal;
import com.ccms.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {
    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER')")
    public List<ApiDtos.UserSummaryDto> listUsers(@AuthenticationPrincipal CcmsPrincipal principal) {
        return userService.listUsers(principal);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.UserSummaryDto createUser(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.CreateUserRequest req
    ) {
        return userService.createUser(req, principal);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.UserSummaryDto updateUser(
        @PathVariable("id") String userId,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.UpdateUserRequest req
    ) {
        return userService.updateUser(userId, req, principal);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public void deleteUser(
        @PathVariable("id") String userId,
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        userService.deleteUser(userId, principal);
    }
}
