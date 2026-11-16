package com.ccms.security;

import java.util.List;

public record CcmsPrincipal(
    String principalType, // "USER" or "DEVICE"
    String id,            // userId or deviceUuid
    String emailOrCode,
    List<String> roles
) {
    public boolean isDevice() {
        return "DEVICE".equals(principalType);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
