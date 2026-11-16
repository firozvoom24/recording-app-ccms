package com.ccms.service;

import com.ccms.domain.AuditLogEntity;
import com.ccms.repository.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

@Service
public class AuditService {
    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public void log(
        String actorType,
        String actorId,
        String action,
        String resourceType,
        String resourceId,
        String detailsJson
    ) {
        AuditLogEntity entry = new AuditLogEntity();
        entry.setId(UUID.randomUUID().toString());
        entry.setActorType(actorType);
        entry.setActorId(actorId);
        entry.setAction(action);
        entry.setResourceType(resourceType);
        entry.setResourceId(resourceId);
        entry.setDetailsJson(detailsJson);

        ServletRequestAttributes attrs =
            (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs != null) {
            HttpServletRequest req = attrs.getRequest();
            entry.setCorrelationId(req.getHeader("X-Correlation-ID"));
            entry.setIpAddress(req.getRemoteAddr());
        }
        auditLogRepository.save(entry);
    }
}
