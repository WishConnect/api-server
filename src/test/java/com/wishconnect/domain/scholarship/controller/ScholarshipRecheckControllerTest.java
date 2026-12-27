package com.wishconnect.domain.scholarship.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckHoldResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckResponse;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.service.ScholarshipRecheckService;
import com.wishconnect.global.audit.AdminAction;
import com.wishconnect.global.audit.AdminAuditLogService;
import com.wishconnect.global.config.SecurityConfig;
import com.wishconnect.global.jwt.JwtAuthenticationEntryPoint;
import com.wishconnect.global.jwt.JwtProvider;
import com.wishconnect.global.jwt.WithdrawnTokenStore;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(ScholarshipRecheckController.class)
@Import({SecurityConfig.class, JwtAuthenticationEntryPoint.class})
@DisplayName("공개 공고 재점검 API")
class ScholarshipRecheckControllerTest {

	private static final String PATH = "/api/v1/scholarships/admin/recheck";
	private static final UUID ACTOR = UUID.randomUUID();

	@Autowired private MockMvc mvc;
	@MockBean private ScholarshipRecheckService service;
	@MockBean private AdminAuditLogService auditLogService;
	@MockBean private JwtProvider jwtProvider;
	@MockBean private WithdrawnTokenStore withdrawnTokenStore;

	private static MockHttpServletRequestBuilder hold(String body) {
		return post(PATH + "/hold").contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private static MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder request) {
		return request.with(authentication(new UsernamePasswordAuthenticationToken(
				ACTOR.toString(), null, AuthorityUtils.createAuthorityList("ROLE_ADMIN"))));
	}

	@Test
	@DisplayName("비로그인과 일반 회원은 목록도 전환도 쓸 수 없다")
	void rejectsNonAdmin() throws Exception {
		mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
		mvc.perform(hold("{\"scholarshipIds\":[1]}")).andExpect(status().isUnauthorized());
		mvc.perform(get(PATH).with(user("member").roles("USER"))).andExpect(status().isForbidden());
		mvc.perform(hold("{\"scholarshipIds\":[1],\"dryRun\":false}").with(user("member").roles("USER")))
				.andExpect(status().isForbidden());
		verifyNoInteractions(service);
	}

	@Test
	@DisplayName("dryRun 을 생략하면 미리보기이고 감사 기록을 남기지 않는다")
	void defaultsToPreview() throws Exception {
		given(service.hold(any(), anyBoolean())).willReturn(result(true));

		mvc.perform(asAdmin(hold("{\"scholarshipIds\":[1]}"))).andExpect(status().isOk());

		verify(service).hold(List.of(1L), true);
		verifyNoInteractions(auditLogService);
	}

	@Test
	@DisplayName("실행하면 공고마다 감사 기록을 남긴다")
	void recordsEachHeldScholarship() throws Exception {
		given(service.hold(any(), anyBoolean())).willReturn(result(false));

		mvc.perform(asAdmin(hold("{\"scholarshipIds\":[1],\"dryRun\":false}"))).andExpect(status().isOk());

		verify(service).hold(List.of(1L), false);
		verify(auditLogService).record(eq(ACTOR), eq(AdminAction.SCHOLARSHIP_HOLD), eq("SCHOLARSHIP"), eq(1L),
				anyString());
	}

	@Test
	@DisplayName("고른 공고가 없으면 거부한다")
	void rejectsEmptySelection() throws Exception {
		mvc.perform(asAdmin(hold("{\"scholarshipIds\":[],\"dryRun\":false}"))).andExpect(status().isBadRequest());
		verifyNoInteractions(service);
	}

	private static ScholarshipRecheckHoldResponse result(boolean dryRun) {
		return new ScholarshipRecheckHoldResponse(dryRun, List.of(new ScholarshipRecheckResponse.Item(1L, "공고", "기관",
				RecruitmentStatus.OPEN, null, List.of("TARGET_SCHOOL_UNKNOWN"), TargetSchoolScope.UNKNOWN,
				DataStatus.UNVERIFIED, 1, 0)), List.of(), 1, 0);
	}
}
