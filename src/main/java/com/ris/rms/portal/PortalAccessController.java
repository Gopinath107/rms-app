package com.ris.rms.portal;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class PortalAccessController {
    private final PortalAccessProperties properties;
    private final RisPortalEmployeeSyncService employeeSyncService;

    public PortalAccessController(PortalAccessProperties properties, RisPortalEmployeeSyncService employeeSyncService) {
        this.properties = properties;
        this.employeeSyncService = employeeSyncService;
    }

    @GetMapping("/api/portal/access")
    public ResponseEntity<Map<String, Object>> access(HttpServletRequest request) {
        Object access = request.getAttribute(PortalAccessClient.Access.class.getName());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("success", true,
                "result", Map.of("managed", properties.isEnabled(), "permissions", access instanceof PortalAccessClient.Access context ? context.permissions() : java.util.Set.of())));
    }

    @PostMapping("/api/portal/sync-employees")
    public ResponseEntity<Map<String, Object>> syncEmployees() {
        employeeSyncService.syncNow();
        return ResponseEntity.ok(Map.of("success", true, "message", "Employees synced"));
    }
}
