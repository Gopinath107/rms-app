package com.ris.rms.portal;

import com.ris.rms.repository.EmployeeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class InternalResourcingPolicy {
    private final PortalAccessProperties properties;
    private final PortalAccessClient client;
    private final EmployeeRepository employees;

    public boolean enabled() { return properties.isEnabled(); }

    /** Staff account administration and internal resourcing are not filtered by RIS Portal eligibility. */
    public boolean filterDirectory() {
        return false;
    }

    public Set<Long> eligible(long companyId) { return client.eligible(companyId); }

    public void requireAvailable(long employeeId) {
        // Resourcing eligibility in RIS Portal is no longer enforced.
    }
}
