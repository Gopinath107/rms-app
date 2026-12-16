package com.ris.rms.service.impl;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.ris.rms.dto.AuthUserDto;
import com.ris.rms.entity.Company;
import com.ris.rms.entity.Role;
import com.ris.rms.entity.UserAccount;
import com.ris.rms.repository.CompanyRepository;
import com.ris.rms.repository.RoleRepository;
import com.ris.rms.repository.UserAccountRepository;
import com.ris.rms.security.JwtUtil;
import com.ris.rms.security.PasswordHashUtil;
import com.ris.rms.service.AuthService;
import com.ris.rms.portal.RisPortalEmployeeService;
import com.ris.rms.portal.PortalAccessClient;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import com.ris.rms.entity.PasswordResetToken;
import com.ris.rms.repository.PasswordResetTokenRepository;
import com.ris.rms.service.EmailService;
import com.ris.rms.dto.AuthRoleOptionDto;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AuthServiceImpl implements AuthService {

	private final UserAccountRepository userRepo;
	private final CompanyRepository companyRepo;
	private final RoleRepository roleRepo;
	private final JwtUtil jwtUtil;
	private final PasswordHashUtil passwordHashUtil;
	private final PasswordResetTokenRepository passwordResetTokenRepo;
	private final EmailService emailService;
	private final PortalAccessClient portalAccess;
	private final RisPortalEmployeeService risPortalEmployeeService;

	@Override
	public AuthUserDto login(String email, String password, Long requestedRoleId) {
		if (!StringUtils.hasText(email) || !StringUtils.hasText(password)) {
			throw new IllegalArgumentException("email and password are required");
		}

		// RIS Portal remains the identity source; RMS never needs a copied password.
		RisPortalEmployeeService.PortalUserAuth portalUser = risPortalEmployeeService
				.authenticate(email, password, passwordHashUtil)
				.orElseThrow(() -> new IllegalArgumentException("Invalid RIS Portal credentials"));

		return createAuthenticatedUser(portalUser, requestedRoleId);
	}

	@Override
	public AuthUserDto loginWithRmsLaunchCode(String code) {
		RisPortalEmployeeService.PortalUserAuth portalUser = risPortalEmployeeService.consumeRmsLaunchCode(code)
				.flatMap(risPortalEmployeeService::findUserAuth)
				.orElseThrow(() -> new IllegalArgumentException("RMS launch code is invalid or expired"));
		if (Boolean.FALSE.equals(portalUser.isActive()) || Boolean.TRUE.equals(portalUser.isLocked())) {
			throw new AccessDeniedException("Your RIS Portal account is inactive or locked.");
		}
		if (!portalUser.hasRmsAccess()) {
			throw new AccessDeniedException("Your RMS access has not been granted or was removed in RIS Portal");
		}
		return createAuthenticatedUser(portalUser, null);
	}

	private AuthUserDto createAuthenticatedUser(RisPortalEmployeeService.PortalUserAuth portalUser, Long requestedRoleId) {
		// Only active RIS Portal employees can log into RMS
		if (portalUser.employeeId() == null) {
			throw new AccessDeniedException("Only active RIS Portal employees can log into RMS");
		}

		if (!portalUser.hasRmsAccess()) {
			throw new AccessDeniedException("Your RMS access has not been granted or was removed in RIS Portal");
		}

		String authenticatedEmail = portalUser.email();
		UserAccount existingUser = userRepo.findByEmailIgnoreCase(authenticatedEmail).orElse(null);

		if (existingUser != null && Boolean.FALSE.equals(existingUser.getIsActive())) {
			throw new IllegalArgumentException("User is inactive");
		}

		Long portalCompId = portalUser.companyId();
		Long compId = (existingUser != null && existingUser.getCompanyId() != null)
				? existingUser.getCompanyId()
				: ((portalCompId != null && companyRepo.existsById(portalCompId)) ? portalCompId : 1L);

		Long userId = existingUser != null ? existingUser.getUserId() : portalUser.userId();
		List<Long> myRoles = (existingUser != null && existingUser.getRoleIds() != null && !existingUser.getRoleIds().isEmpty())
				? existingUser.getRoleIds()
				: resolveRmsRoles(portalUser);

		// Build in-memory verification context without inserting or updating rms.employee / rms.user_account
		UserAccount accessCheckTarget = existingUser != null ? existingUser : new UserAccount();
		if (existingUser == null) {
			accessCheckTarget.setUserId(userId);
			accessCheckTarget.setCompanyId(compId);
			accessCheckTarget.setEmployeeId(portalUser.employeeId());
			accessCheckTarget.setEmail(authenticatedEmail);
			accessCheckTarget.setName(portalUser.getFullName());
			accessCheckTarget.setIsActive(true);
		}
		portalAccess.access(accessCheckTarget);

		AuthUserDto out = new AuthUserDto();
		out.setUserId(userId);
		out.setCompanyId(compId);
		out.setEmail(authenticatedEmail);
		out.setIsActive(true);
		// Always use the authoritative RIS Portal employee_id and name
		out.setEmployeeId(portalUser.employeeId());
		out.setEmployeeName(portalUser.getFullName());

		companyRepo.findById(compId).map(Company::getCompanyName).ifPresent(out::setCompanyName);

		Long finalRoleId;
		if (myRoles == null || myRoles.isEmpty()) {
			if (requestedRoleId != null) {
				throw new IllegalArgumentException("User has no roles assigned");
			}
			finalRoleId = 3L;
		} else if (requestedRoleId != null) {
			if (myRoles.contains(requestedRoleId)) {
				finalRoleId = requestedRoleId;
			} else {
				throw new IllegalArgumentException(
						"User is not authorized for the requested role ID: " + requestedRoleId);
			}
		} else {
			finalRoleId = myRoles.get(0);
		}

		if (finalRoleId != null) {
			out.setRoleId(finalRoleId);
			roleRepo.findById(finalRoleId).map(Role::getRoleName).ifPresent(out::setRoleName);
		}
		out.setAvailableRoles(resolveRoleOptions(myRoles));

		String token = jwtUtil.generateToken(authenticatedEmail, authenticatedEmail, userId);
		out.setToken(token);

		return out;
	}

	private List<Long> resolveRmsRoles(RisPortalEmployeeService.PortalUserAuth portalUser) {
		if (portalUser.isSuperAdmin() || (portalUser.rmsPermissions() != null && portalUser.rmsPermissions().contains("RMS_ADMIN"))) {
			return List.of(6L, 1L, 2L, 3L, 4L, 5L, 7L);
		}
		return mapPortalRolesToRmsRoleIds(portalUser.roles());
	}

	static List<Long> mapPortalRolesToRmsRoleIds(List<String> portalRoles) {
		if (portalRoles == null || portalRoles.isEmpty()) {
			return List.of(3L);
		}
		Set<Long> roleIds = new LinkedHashSet<>();
		for (String portalRole : portalRoles) {
			Long roleId = mapPortalRoleToRmsRoleId(portalRole);
			if (roleId != null) {
				roleIds.add(roleId);
			}
		}
		return roleIds.isEmpty() ? List.of(3L) : List.copyOf(roleIds);
	}

	private static Long mapPortalRoleToRmsRoleId(String portalRole) {
		if (portalRole == null || portalRole.isBlank()) return null;
		String upper = portalRole.toUpperCase(java.util.Locale.ROOT);
		if (upper.contains("SUPER_ADMIN") || upper.contains("IT_ADMIN") || upper.contains("SYSTEM_ADMIN")) return 6L;
		if (upper.contains("HR")) return 1L;
		if (upper.contains("PMO")) return 3L;
		if (upper.contains("PORTFOLIO")) return 4L;
		if (upper.contains("SALES")) return 5L;
		if (upper.contains("INTERVIEW") || upper.contains("PANEL")) return 7L;
		if (upper.contains("PROJECT_MANAGER") || upper.equals("PM") || upper.contains("MANAGER")) return 2L;
		return null;
	}

	private List<AuthRoleOptionDto> resolveRoleOptions(List<Long> roleIds) {
		if (roleIds == null || roleIds.isEmpty()) return List.of();
		Set<Long> uniqueRoleIds = new LinkedHashSet<>(roleIds);
		Map<Long, Role> rolesById = new HashMap<>();
		for (Role role : roleRepo.findAllById(uniqueRoleIds)) {
			rolesById.put(role.getRoleId(), role);
		}
		List<AuthRoleOptionDto> options = new ArrayList<>();
		for (Long roleId : uniqueRoleIds) {
			Role role = rolesById.get(roleId);
			if (role != null && role.getRoleName() != null && !role.getRoleName().isBlank()) {
				options.add(new AuthRoleOptionDto(role.getRoleId(), role.getRoleName()));
			}
		}
		return List.copyOf(options);
	}

	@Override
	@Transactional(readOnly = false)
	public void generateAndSendOtp(String email) {
		UserAccount ua = userRepo.findByEmailIgnoreCase(email)
				.orElseThrow(() -> new IllegalArgumentException("No account found with this email address."));

		if (ua.getIsActive() == null || !ua.getIsActive()) {
			throw new IllegalArgumentException("User is inactive");
		}

		String otp = String.format("%06d", new Random().nextInt(999999));
		PasswordResetToken token = new PasswordResetToken();
		token.setEmail(email.toLowerCase());

		token.setOtp(otp);
		token.setExpiryDate(LocalDateTime.now().plusSeconds(90));
		token.setIsUsed(false);

		passwordResetTokenRepo.save(token);

		boolean sent;
		try {
			sent = Boolean.TRUE.equals(emailService.sendPasswordResetOtpAsync(email, otp).get(15, TimeUnit.SECONDS));
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while sending OTP email.", ie);
		} catch (Exception ex) {
			throw new IllegalStateException("Failed to send OTP email.", ex);
		}
		if (!sent) {
			throw new IllegalStateException("Failed to send OTP email. Check SMTP configuration.");
		}
	}

	@Override
	public void verifyOtp(String email, String otp) {
		PasswordResetToken token = passwordResetTokenRepo.findByEmailIgnoreCaseAndOtpAndIsUsedFalse(email, otp)
				.orElseThrow(() -> new IllegalArgumentException("Invalid OTP."));

		if (token.getExpiryDate().isBefore(LocalDateTime.now())) {
			throw new IllegalArgumentException("Expired OTP.");
		}
	}

	@Override
	@Transactional(readOnly = false)
	public void resetPassword(String email, String otp, String newPassword) {
		if (!StringUtils.hasText(newPassword) || newPassword.length() < 6) {
			throw new IllegalArgumentException("Password must be at least 6 characters long.");
		}

		PasswordResetToken token = passwordResetTokenRepo.findByEmailIgnoreCaseAndOtpAndIsUsedFalse(email, otp)
				.orElseThrow(() -> new IllegalArgumentException("Invalid OTP."));

		if (token.getExpiryDate().isBefore(LocalDateTime.now())) {
			throw new IllegalArgumentException("Expired OTP.");
		}

		UserAccount ua = userRepo.findByEmailIgnoreCase(email)
				.orElseThrow(() -> new IllegalArgumentException("No account found with this email address."));

		String hashed = passwordHashUtil.hashPassword(newPassword);
		ua.setPasswordHash(hashed);
		userRepo.save(ua);

		token.setIsUsed(true);
		passwordResetTokenRepo.save(token);
	}
}
