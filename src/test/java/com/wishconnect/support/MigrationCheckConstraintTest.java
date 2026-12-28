package com.wishconnect.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria;
import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.entity.TimelineDateType;
import com.wishconnect.domain.scholarship.entity.TimelineOrigin;
import com.wishconnect.domain.scholarship.entity.TimelineStageCode;
import com.wishconnect.global.operation.AdminJobFailureType;
import com.wishconnect.global.operation.AdminJobStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 마이그레이션 SQL 의 CHECK 값 목록이 엔티티 enum 과 정확히 같은지.
 *
 * <p>운영은 {@code ddl-auto: validate} 라 CHECK 내용을 보지 않는다. 값이 어긋나면 기동은 되고 그 값을 쓰는
 * INSERT·UPDATE 만 500 이 난다(2026-08 essay_status·scholarship_type 사고). SQL 을 고치거나 enum 에 값을
 * 더하면 이 테스트가 먼저 깨지게 한다.
 */
class MigrationCheckConstraintTest {

	private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

	static Set<String> checkValues(String file, String constraint) throws IOException {
		String sql = Files.readString(MIGRATIONS.resolve(file), StandardCharsets.UTF_8);
		// 주석(되돌리기 SQL)은 빼고 본다.
		String live = sql.lines().filter(line -> !line.trim().startsWith("--"))
				.reduce("", (a, b) -> a + "\n" + b);
		Matcher matcher = Pattern.compile("CONSTRAINT\\s+" + constraint + "\\s+CHECK\\s*\\(\\s*\\w+\\s+IN\\s*\\(([^)]*)\\)",
				Pattern.CASE_INSENSITIVE).matcher(live);
		assertThat(matcher.find()).as(file + " 에서 " + constraint + " 를 찾지 못했다").isTrue();
		Set<String> values = new LinkedHashSet<>();
		Matcher value = Pattern.compile("'([^']+)'").matcher(matcher.group(1));
		while (value.find()) {
			values.add(value.group(1));
		}
		return values;
	}

	static Set<String> enumNames(Class<? extends Enum<?>> type) {
		Set<String> names = new LinkedHashSet<>();
		Arrays.stream(type.getEnumConstants()).forEach(constant -> names.add(constant.name()));
		return names;
	}

	@Test
	@DisplayName("admin_job_run.status CHECK = AdminJobStatus")
	void jobStatus() throws IOException {
		assertThat(checkValues("V20261003_01__admin_job_failure.sql", "admin_job_run_status_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(AdminJobStatus.class));
	}

	@Test
	@DisplayName("admin_audit_log.action CHECK = AdminAction")
	void auditAction() throws IOException {
		assertThat(checkValues("V20261227_02__scholarship_hold_action.sql", "admin_audit_log_action_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(com.wishconnect.global.audit.AdminAction.class));
	}

	@Test
	@DisplayName("admin_job_failure.failure_type CHECK = AdminJobFailureType")
	void failureType() throws IOException {
		assertThat(checkValues("V20261003_01__admin_job_failure.sql", "admin_job_failure_failure_type_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(AdminJobFailureType.class));
	}

	@Test
	@DisplayName("raw_scholarship.dismissed_reason CHECK = RawDismissReason")
	void rawDismissReason() throws IOException {
		assertThat(checkValues("V20261026_01__raw_scholarship_dismiss.sql", "raw_scholarship_dismissed_reason_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(
						com.wishconnect.domain.scholarship.entity.RawDismissReason.class));
	}

	private static final String TIMELINE_MIGRATION = "V20261006_01__scholarship_timeline_manual_schedule.sql";

	@Test
	@DisplayName("scholarship_timeline.stage_code CHECK = TimelineStageCode")
	void timelineStageCode() throws IOException {
		assertThat(checkValues(TIMELINE_MIGRATION, "scholarship_timeline_stage_code_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(TimelineStageCode.class));
	}

	@Test
	@DisplayName("scholarship_timeline.date_type CHECK = TimelineDateType")
	void timelineDateType() throws IOException {
		assertThat(checkValues(TIMELINE_MIGRATION, "scholarship_timeline_date_type_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(TimelineDateType.class));
	}

	@Test
	@DisplayName("scholarship_timeline.origin CHECK = TimelineOrigin")
	void timelineOrigin() throws IOException {
		assertThat(checkValues(TIMELINE_MIGRATION, "scholarship_timeline_origin_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(TimelineOrigin.class));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("eligibilityChecks")
	@DisplayName("대상 학교·조건 단위 CHECK = enum")
	void eligibilityColumns(String constraint, Class<? extends Enum<?>> type) throws IOException {
		assertThat(checkValues("V20261227_01__scholarship_target_school.sql", constraint))
				.containsExactlyInAnyOrderElementsOf(enumNames(type));
	}

	@Test
	@DisplayName("scholarship_condition.route_scope CHECK = ConditionScope")
	void conditionRouteScope() throws IOException {
		assertThat(checkValues("V20261228_01__scholarship_condition_route.sql",
				"scholarship_condition_route_scope_check"))
				.containsExactlyInAnyOrderElementsOf(enumNames(ConditionScope.class));
	}

	static Stream<Arguments> eligibilityChecks() {
		return Stream.of(
				Arguments.of("scholarship_target_school_scope_check", TargetSchoolScope.class),
				Arguments.of("scholarship_eligibility_data_status_check", EligibilityCriteria.DataStatus.class),
				Arguments.of("scholarship_condition_criterion_status_check", CriterionStatus.class),
				Arguments.of("scholarship_condition_metric_check", EligibilityCriteria.Metric.class),
				Arguments.of("scholarship_condition_academic_period_check", EligibilityCriteria.AcademicPeriod.class),
				Arguments.of("scholarship_condition_residence_subject_check", EligibilityCriteria.ResidenceSubject.class),
				Arguments.of("scholarship_condition_residence_basis_check", EligibilityCriteria.ResidenceBasis.class));
	}
}
