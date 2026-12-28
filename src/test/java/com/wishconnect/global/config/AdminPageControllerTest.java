package com.wishconnect.global.config;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wishconnect.global.jwt.AdminAuthCookie;
import com.wishconnect.global.jwt.JwtAuthenticationEntryPoint;
import com.wishconnect.global.jwt.JwtProvider;
import com.wishconnect.global.jwt.WithdrawnTokenStore;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AdminPageController.class)
@Import({SecurityConfig.class, JwtAuthenticationEntryPoint.class})
@DisplayName("관리자 콘솔 화면 접근")
class AdminPageControllerTest {

	@Autowired private MockMvc mockMvc;
	@MockBean private JwtProvider jwtProvider;
	@MockBean private WithdrawnTokenStore withdrawnTokenStore;

	@Test
	@DisplayName("짧은 /admin 주소는 보호 대상 콘솔로 보낸다")
	void redirectsShortUrl() throws Exception {
		mockMvc.perform(get("/admin"))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/admin/console"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"/admin/", "/admin/index.html", "/admin/layout-preview.html"})
	@DisplayName("예전 콘솔·미리보기 주소는 관리자에게도 파일 대신 콘솔로 보낸다")
	void redirectsLegacyUrlsToConsole(String path) throws Exception {
		givenAdminToken();

		mockMvc.perform(get(path).cookie(new Cookie(AdminAuthCookie.NAME, "admin-token")))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/admin/console"));
	}

	@Test
	@DisplayName("인증 쿠키가 없으면 로그인 화면으로 보낸다")
	void redirectsAnonymousToLogin() throws Exception {
		mockMvc.perform(get("/admin/console"))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/admin/login.html"));
	}

	@Test
	@DisplayName("ADMIN 쿠키가 있으면 콘솔 HTML을 반환한다")
	void servesConsoleForAdmin() throws Exception {
		givenAdminToken();

		mockMvc.perform(get("/admin/console")
						.cookie(new Cookie(AdminAuthCookie.NAME, "admin-token")))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith("text/html"))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("/admin/admin-core.js")));
	}

	@Test
	@DisplayName("콘솔이 쓰는 로그인 화면과 스크립트는 그대로 열린다")
	void keepsConsoleAssets() throws Exception {
		mockMvc.perform(get("/admin/login.html"))
				.andExpect(status().isOk());

		givenAdminToken();
		// 콘솔 HTML 이 불러오는 공통 부품·스타일까지 열려야 화면이 그려진다.
		for (String asset : new String[] {"/admin/admin-console.js", "/admin/admin-core.js", "/admin/admin-audit.js", "/admin/admin-eligibility.js",
				"/admin/admin-console.css"}) {
			mockMvc.perform(get(asset)
							.cookie(new Cookie(AdminAuthCookie.NAME, "admin-token")))
					.andExpect(status().isOk());
		}
		// 선발 일정 편집기가 실린 스크립트인지(정적 파일은 jar 에서 나가므로 빌드 누락을 여기서 잡는다). 한글은 응답 문자셋 때문에 피한다.
		mockMvc.perform(get("/admin/admin-console.js").cookie(new Cookie(AdminAuthCookie.NAME, "admin-token")))
				.andExpect(content().string(org.hamcrest.Matchers.allOf(
						org.hamcrest.Matchers.containsString("data-schedule-slot"),
						org.hamcrest.Matchers.containsString("payload.timeline"),
						org.hamcrest.Matchers.containsString("periodLocked"))));
	}

	private void givenAdminToken() {
		UUID userId = UUID.randomUUID();
		given(jwtProvider.validateToken("admin-token")).willReturn(true);
		given(jwtProvider.getUserId("admin-token")).willReturn(userId);
		given(jwtProvider.getRole("admin-token")).willReturn("ADMIN");
		given(withdrawnTokenStore.isWithdrawn(userId)).willReturn(false);
	}
}
