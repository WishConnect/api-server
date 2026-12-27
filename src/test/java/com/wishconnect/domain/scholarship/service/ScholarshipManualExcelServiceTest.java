package com.wishconnect.domain.scholarship.service;

import java.util.List;
import com.wishconnect.global.exception.ErrorCode;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.wishconnect.domain.scholarship.dto.ManualExcelImportResult;
import com.wishconnect.domain.scholarship.dto.ScholarshipManualFullRequest;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

@ExtendWith(MockitoExtension.class)
@DisplayName("통합 수기 등록 엑셀")
class ScholarshipManualExcelServiceTest {

	@Mock private ScholarshipManualAggregateService aggregateService;
	private ScholarshipManualExcelService service;

	@BeforeEach
	void setUp() {
		service = new ScholarshipManualExcelService(aggregateService);
	}

	@Test
	@DisplayName("양식은 장학금·조건·제출서류·이미지 4개 시트를 제공한다")
	void templateHasFourSheets() throws Exception {
		try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(service.template()))) {
			assertThat(workbook.getNumberOfSheets()).isEqualTo(4);
			assertThat(workbook.getSheet("장학금")).isNotNull();
			assertThat(workbook.getSheet("조건")).isNotNull();
			assertThat(workbook.getSheet("제출서류")).isNotNull();
			assertThat(workbook.getSheet("이미지")).isNotNull();
		}
	}

	@Test
	@DisplayName("dry-run은 4개 시트를 요청으로 조립하지만 DB 등록은 호출하지 않는다")
	void dryRun() throws Exception {
		ManualExcelImportResult result = service.importFile(workbook(), true);

		assertThat(result.totalRows()).isEqualTo(1);
		assertThat(result.createdRows()).isEqualTo(1);
		assertThat(result.errorCount()).isZero();
		verify(aggregateService, never()).create(any());
	}

	@Test
	@DisplayName("실제 반영은 임시키가 같은 조건·서류·이미지를 한 요청으로 등록한다")
	void apply() throws Exception {
		service.importFile(workbook(), false);

		ArgumentCaptor<ScholarshipManualFullRequest> captor =
				ArgumentCaptor.forClass(ScholarshipManualFullRequest.class);
		verify(aggregateService).create(captor.capture());
		ScholarshipManualFullRequest request = captor.getValue();
		assertThat(request.title()).isEqualTo("건국희망 장학");
		assertThat(request.conditions()).hasSize(1);
		assertThat(request.conditions().get(0).refLabels()).containsExactly("서울 광진구");
		assertThat(request.documents()).hasSize(1);
		assertThat(request.imageSourceUrl()).isEqualTo("https://example.com/poster.jpg");
		// 엑셀은 일정 시트가 없다. timeline=null 이라 서버는 일정을 건드리지 않는다(빈 목록이면 지운다).
		assertThat(request.timeline()).isNull();
		assertThat(request.periodLocked()).isNull();
	}

	@Test
	@DisplayName("단위 칸을 채우면 저장 규약으로 바꾸고, 단위가 없는 옛 양식의 수치는 단위 미확인으로 둔다")
	void readsUnits() throws Exception {
		service.importFile(workbook("GTE", "3.5", "평점"), false);
		service.importFile(workbook("EQ", "2", "학년"), false);
		service.importFile(workbook("GTE", "350", null), false);

		ArgumentCaptor<ScholarshipManualFullRequest> captor =
				ArgumentCaptor.forClass(ScholarshipManualFullRequest.class);
		verify(aggregateService, org.mockito.Mockito.times(3)).create(captor.capture());
		List<ScholarshipManualFullRequest.Condition> rows = captor.getAllValues().stream()
				.map(request -> request.conditions().get(0)).toList();
		assertThat(rows.get(0).valueInt()).isEqualTo(350);
		assertThat(rows.get(0).criterion().metric()).isEqualTo(Metric.GPA);
		assertThat(rows.get(0).criterion().gpaScale()).isNull();
		assertThat(rows.get(1).operator()).isEqualTo(ConditionOperator.BETWEEN);
		assertThat(rows.get(1).valueInt()).isEqualTo(3);
		assertThat(rows.get(1).valueIntMax()).isEqualTo(4);
		assertThat(rows.get(2).valueInt()).isEqualTo(350);
		assertThat(rows.get(2).criterion()).isNull();
	}

	@Test
	@DisplayName("조건 유형과 맞지 않는 단위는 미리보기에서도 오류로 알린다")
	void rejectsWrongUnit() {
		assertThatThrownBy(() -> service.importFile(workbook("GTE", "3", "지원구간"), true))
				.isInstanceOf(CustomException.class)
				.extracting("errorCode").isEqualTo(ErrorCode.CONDITION_CRITERION_INVALID);
	}

	/** 조건 시트의 첫 행만 수치 조건으로 바꾼다. 학년 단위면 학년 조건, 그 밖에는 성적 조건. */
	private MockMultipartFile workbook(String operator, String value, String unit) throws Exception {
		try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(workbook().getBytes()));
				ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			Row row = workbook.getSheet("조건").getRow(1);
			row.getCell(1).setCellValue("학년".equals(unit) ? "GRADE_LEVEL" : "ACADEMIC_CRITERIA");
			row.getCell(3).setCellValue(operator);
			row.getCell(4).setCellValue("원문");
			row.createCell(5).setCellValue(Double.parseDouble(value));
			row.removeCell(row.getCell(7));
			if (unit != null) {
				row.createCell(8).setCellValue(unit);
			}
			workbook.write(output);
			return new MockMultipartFile("file", "manual.xlsx", null, output.toByteArray());
		}
	}

	private MockMultipartFile workbook() throws Exception {
		try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			var main = workbook.createSheet("장학금"); main.createRow(0);
			Row scholarship = main.createRow(1);
			scholarship.createCell(0).setCellValue("TEMP-001");
			scholarship.createCell(1).setCellValue("건국희망 장학");
			scholarship.createCell(2).setCellValue("건국대학교");
			scholarship.createCell(3).setCellValue("INTERNAL");
			scholarship.createCell(4).setCellValue("OPEN");
			scholarship.createCell(5).setCellValue("2026-08-19 00:00");
			scholarship.createCell(6).setCellValue("2026-09-04 23:59");

			var conditions = workbook.createSheet("조건"); conditions.createRow(0);
			Row condition = conditions.createRow(1);
			condition.createCell(0).setCellValue("TEMP-001");
			condition.createCell(1).setCellValue("REGION_RESIDENCY");
			condition.createCell(2).setCellValue("REQUIRED");
			condition.createCell(3).setCellValue("IN");
			condition.createCell(4).setCellValue("서울 거주자");
			condition.createCell(7).setCellValue("서울 광진구");

			var documents = workbook.createSheet("제출서류"); documents.createRow(0);
			Row document = documents.createRow(1);
			document.createCell(0).setCellValue("TEMP-001");
			document.createCell(1).setCellValue("신청서");
			document.createCell(2).setCellValue(false);
			document.createCell(3).setCellValue(0);

			var images = workbook.createSheet("이미지"); images.createRow(0);
			Row image = images.createRow(1);
			image.createCell(0).setCellValue("TEMP-001");
			image.createCell(1).setCellValue("https://example.com/poster.jpg");

			workbook.write(output);
			return new MockMultipartFile("file", "manual.xlsx",
					"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
		}
	}
}
