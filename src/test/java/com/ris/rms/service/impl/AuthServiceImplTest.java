package com.ris.rms.service.impl;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AuthServiceImplTest {
	@Test
	void mapsEveryAssignedPortalRoleToItsRmsRole() {
		assertThat(AuthServiceImpl.mapPortalRolesToRmsRoleIds(List.of(
				"PROJECT_MANAGER",
				"PORTFOLIO_MANAGER",
				"SALES_MANAGER",
				"HR",
				"HR"
		))).containsExactly(2L, 4L, 5L, 1L);
	}

	@Test
	void fallsBackToDefaultRoleWhenNoPortalRoleIsMapped() {
		assertThat(AuthServiceImpl.mapPortalRolesToRmsRoleIds(List.of("EMPLOYEE"))).containsExactly(3L);
	}
}
