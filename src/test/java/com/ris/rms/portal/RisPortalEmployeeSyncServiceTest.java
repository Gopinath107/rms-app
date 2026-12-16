package com.ris.rms.portal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RisPortalEmployeeSyncServiceTest {
	@Test
	void onlyActiveNonDeletedDevelopmentEmployeesAreEligible() {
		assertThat(RisPortalEmployeeSyncService.isEligibleDevelopmentEmployee(true, false, "Development")).isTrue();
		assertThat(RisPortalEmployeeSyncService.isEligibleDevelopmentEmployee(true, false, " development ")).isTrue();
		assertThat(RisPortalEmployeeSyncService.isEligibleDevelopmentEmployee(false, false, "Development")).isFalse();
		assertThat(RisPortalEmployeeSyncService.isEligibleDevelopmentEmployee(true, true, "Development")).isFalse();
		assertThat(RisPortalEmployeeSyncService.isEligibleDevelopmentEmployee(true, false, "Marketing")).isFalse();
		assertThat(RisPortalEmployeeSyncService.isEligibleDevelopmentEmployee(true, false, null)).isFalse();
	}
}
