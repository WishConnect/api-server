/*
 * 관리자 콘솔 "대상 학교·자격 검수" 부품. admin-audit.js 다음, admin-console.js 앞에 읽는다.
 *
 * - 대상 학교 편집: 범위, 학교 목록에서 고르기, 근거 문장, 검수 완료, 자동 수집 값으로 되돌리기
 * - 조건 행의 단위·비교 기준 편집
 * - 통합 공고 조건이 걸리는 전형 편집
 *
 * 규칙은 서버 ScholarshipEligibilityEditor 가 정한다. 여기서는 값을 모으고 서버가 알려 준 이유를 보여 준다.
 */
(root => {
	'use strict';

	const WC = root.WC;
	const {api, ui, esc, label, options, badge, tip, textOrNull} = WC;

	/** 조건 유형별로 고를 수 있는 단위(서버 ConditionValueUnits.metricsOf 와 같음). */
	const METRICS = {INCOME_CRITERIA: ['INCOME_BRACKET'], ACADEMIC_CRITERIA: ['GPA', 'EARNED_CREDITS', 'PERCENTILE'],
		GRADE_LEVEL: ['GRADE_YEAR', 'SEMESTER']};
	const EMPTY_CRITERION = {status: null, metric: null, academicPeriod: null, gpaScale: null, residenceSubject: null,
		residenceBasis: null, residenceMinMonths: null, residenceSince: null};

	/* ================================================================== 조건의 단위·비교 기준 */

	const metricOptions = (type, current) => '<option value="">단위 선택</option>' + (METRICS[type] || []).map(code =>
		'<option value="' + code + '"' + (code === current ? ' selected' : '') + '>' + esc(label('metric', code)) + '</option>').join('');

	/** 조건 행 아래 줄. 유형에 맞는 칸만 보인다. */
	function criterionHtml(condition) {
		const c = Object.assign({}, EMPTY_CRITERION, condition.criterion);
		const field = (name, control, types) => '<span class="criterion-field" data-for="' + types + '">' + control.replace('data-c', 'data-c="' + name + '"') + '</span>';
		return '<div class="criterion-row">' +
			field('status', '<select class="select" data-c aria-label="자동 판정 여부">' + options('criterionStatus', c.status, '단위 미확인') + '</select>', '*') +
			field('metric', '<select class="select" data-c aria-label="단위">' + metricOptions(condition.conditionType, c.metric) + '</select>', 'INCOME_CRITERIA ACADEMIC_CRITERIA GRADE_LEVEL') +
			field('academicPeriod', '<select class="select" data-c aria-label="기준 학기">' + options('academicPeriod', c.academicPeriod, '기준 학기 모름') + '</select>', 'ACADEMIC_CRITERIA') +
			field('gpaScale', '<input class="input" style="width:110px" data-c type="number" step="0.01" min="0" placeholder="만점(모르면 비움)" aria-label="평점 만점" value="' + esc(c.gpaScale == null ? '' : c.gpaScale) + '">', 'ACADEMIC_CRITERIA') +
			field('residenceSubject', '<select class="select" data-c aria-label="거주 주체">' + options('residenceSubject', c.residenceSubject, '거주 주체 모름') + '</select>', 'REGION_RESIDENCY') +
			field('residenceBasis', '<select class="select" data-c aria-label="거주 기준">' + options('residenceBasis', c.residenceBasis, '거주 기준 모름') + '</select>', 'REGION_RESIDENCY') +
			field('residenceMinMonths', '<input class="input" style="width:110px" data-c type="number" min="1" placeholder="거주 개월 수" aria-label="연속 거주 개월 수" value="' + esc(c.residenceMinMonths == null ? '' : c.residenceMinMonths) + '">', 'REGION_RESIDENCY') +
			field('residenceSince', '<input class="input" data-c type="date" title="이 날짜부터 계속 거주" aria-label="거주 시작 기준일" value="' + esc(c.residenceSince || '') + '">', 'REGION_RESIDENCY') +
			'<span class="text-muted text-sm" data-reading></span></div>';
	}

	function readCriterion(row) {
		const type = row.querySelector('[data-field="conditionType"]').value;
		const result = Object.assign({}, EMPTY_CRITERION);
		row.querySelectorAll('[data-for]').forEach(box => {
			if (box.dataset.for !== '*' && !box.dataset.for.split(' ').includes(type)) return;
			const el = box.querySelector('[data-c]');
			result[el.dataset.c] = el.value === '' ? null : el.type === 'number' ? Number(el.value) : el.value;
		});
		return result;
	}

	/** 유형에 맞는 칸만 보이고, 저장될 값을 말로 풀어 보여 준다. */
	function bindCriterion(row) {
		const get = name => row.querySelector('[data-field="' + name + '"]');
		const number = name => get(name).value === '' ? null : Number(get(name).value);
		const refresh = event => {
			const type = get('conditionType').value, metric = row.querySelector('[data-c="metric"]'), status = row.querySelector('[data-c="status"]');
			if (event && event.target === get('conditionType')) metric.innerHTML = metricOptions(type, metric.value);
			// 단위나 기준을 골랐으면 자동 판정 조건이라는 뜻이다. 비워 두면 서버가 저장을 거절한다.
			if (event && event.target.closest('[data-for]') && event.target !== status && event.target.value !== '' && !status.value) status.value = 'STRUCTURED';
			row.querySelectorAll('[data-for]').forEach(box => {
				box.hidden = box.dataset.for !== '*' && !box.dataset.for.split(' ').includes(type);
			});
			const text = WC.audit.criterionText({conditionType: type, operator: get('operator').value,
				valueInt: number('valueInt'), valueIntMax: number('valueIntMax'), criterion: readCriterion(row)});
			row.querySelector('[data-reading]').textContent = text ? '저장될 뜻: ' + text : '';
		};
		row.addEventListener('input', refresh);
		row.addEventListener('change', refresh);
		refresh();
	}

	/* ================================================================== 통합 공고의 전형 */

	/** 조건 행의 전형 줄. 통합 공고이거나 저장된 전형이 있을 때만 보인다. */
	function routeHtml(condition) {
		const r = condition.route || {};
		return '<div class="criterion-row" data-route>' +
			'<span class="criterion-field"><select class="select" data-c="routeScope" aria-label="걸리는 전형">' + options('routeScope', r.scope, '전형 미확인') + '</select></span>' +
			'<span class="criterion-field" data-route-only><input class="input" style="width:110px" data-c="routeNumber" type="number" min="1" placeholder="전형 번호" aria-label="전형 번호" value="' + esc(r.number == null ? '' : r.number) + '"></span>' +
			'<span class="criterion-field" data-route-only><input class="input" data-c="routeName" maxlength="200" placeholder="전형 이름(공고 표기)" aria-label="전형 이름" value="' + esc(r.name || '') + '"></span></div>';
	}

	function readRoute(row) {
		const get = name => row.querySelector('[data-c="' + name + '"]').value;
		const scope = get('routeScope') || null;
		if (scope !== 'ROUTE') return {scope, number: null, name: null};
		return {scope, number: get('routeNumber') === '' ? null : Number(get('routeNumber')), name: textOrNull(get('routeName'))};
	}

	/** 통합 공고 체크와 조건 행의 변화에 맞춰 전형 칸을 보이거나 숨긴다. form 은 조건 행을 모두 담은 요소. */
	function bindRoutes(form) {
		const rows = () => [...form.querySelectorAll('[data-kind="condition"]')];
		const refresh = () => {
			const combined = form.querySelector('[name="combined"]');
			const routed = Boolean(combined && combined.checked) || rows().some(row => readRoute(row).scope);
			rows().forEach(row => {
				row.querySelector('[data-route]').hidden = !routed;
				row.querySelectorAll('[data-route-only]').forEach(box => { box.hidden = readRoute(row).scope !== 'ROUTE'; });
			});
		};
		form.addEventListener('change', event => {
			// 이미 쓴 번호를 고르면 그 전형의 이름을 채운다. 같은 번호에 다른 이름은 서버가 거절한다.
			if (event.target.dataset.c === 'routeNumber') {
				const row = event.target.closest('[data-kind="condition"]'), number = readRoute(row).number;
				const same = rows().filter(other => other !== row).map(readRoute).find(r => r.number != null && r.number === number && r.name);
				const name = row.querySelector('[data-c="routeName"]');
				if (same && !name.value) name.value = same.name;
			}
			refresh();
		});
		refresh();
		return refresh;
	}

	/** 상세 패널의 조건 한 칸: 원문 문장, 저장값, 단위, 비교 방식을 나란히. */
	function conditionBoxHtml(c) {
		const criterion = c.criterion || EMPTY_CRITERION;
		const numbers = [c.valueInt, c.valueIntMax].filter(v => v != null).join(' ~ ');
		const reading = WC.audit.criterionText(c), route = WC.audit.routeText(c);
		return '<div class="box"><b>' + esc(label('conditionType', c.conditionType)) + '</b> · ' + esc(label('necessity', c.necessity)) + ' ' +
			(criterion.status ? badge('criterionStatus', criterion.status) : '<span class="badge b-warning">단위 미확인</span>') +
			(c.autoExtracted ? ' <span class="badge" title="LLM 이 자동으로 뽑은 조건">자동</span>' : '') +
			'<dl class="kv"><dt>원문 문장</dt><dd>' + esc(c.valueString || '-') + '</dd>' +
			(route ? '<dt>전형</dt><dd>' + esc(route) + '</dd>' : '') +
			(numbers ? '<dt>저장값</dt><dd>' + esc(numbers) + '</dd><dt>단위</dt><dd>' + esc(label('metric', criterion.metric, '미확인')) + '</dd>' : '') +
			'<dt>비교 방식</dt><dd>' + esc(label('operator', c.operator)) + '</dd>' +
			(reading ? '<dt>판정 기준</dt><dd>' + esc(reading) + '</dd>' : '') + '</dl></div>';
	}

	/* ================================================================== 대상 학교·검수 상태 */

	/** 상세 패널 구역. */
	function detailHtml(s, suggestion) {
		const target = s.targetSchool || {scope: 'UNKNOWN', schools: []}, status = s.eligibilityStatus || {};
		return '<div class="detail-section"><h3>대상 학교·자격 검수</h3><dl class="kv">' +
			'<dt>대상 학교</dt><dd>' + badge('targetSchoolScope', target.scope) + ' ' + esc((target.schools || []).map(x => x.name).join(', ')) +
				(suggestion ? '<br><span class="text-sm">제안: ' + esc(suggestion.school.name) + ' (교내 공고의 게시 대학). [통합 수정]에서 지정할 수 있습니다.</span>' : '') + '</dd>' +
			'<dt>근거 문장</dt><dd>' + esc(target.evidence || '-') + '</dd>' +
			'<dt>공고를 올린 대학</dt><dd>' + esc(s.postingSchoolName || '-') + '</dd>' +
			'<dt>자격 상태</dt><dd>' + badge('eligibilityStatus', status.dataStatus) +
				(s.eligibilityLocked ? ' <span class="badge b-brand" title="동기화와 재파싱이 대상 학교와 조건을 덮어쓰지 않습니다">잠김</span>' : '') + '</dd>' +
			(status.noRestrictionsEvidence ? '<dt>제한 없음 근거</dt><dd>' + esc(status.noRestrictionsEvidence) + '</dd>' : '') + '</dl></div>';
	}

	const editors = new WeakMap();

	/** 편집 구역을 slot 에 그린다. s 는 상세 응답의 scholarship(새 등록이면 빈 객체), suggestion 은 targetSchoolSuggestion. */
	function mount(slot, s = {}, suggestion = null) {
		const target = s.targetSchool || {scope: 'UNKNOWN', schools: [], evidence: null}, status = s.eligibilityStatus || {};
		const initial = {scope: target.scope, ids: (target.schools || []).map(x => x.id), evidence: target.evidence || ''};
		const schools = new Map((target.schools || []).map(x => [x.id, x.name]));
		const initialNames = [...schools.values()];
		slot.innerHTML = '<div class="sub-form-head"><h3>대상 학교·자격 검수' +
			tip('지원할 수 있는 학생의 학교입니다. 공고를 올린 학교와 다를 수 있습니다. 미확인이면 공개할 수 없습니다.') + '</h3><span>' +
			(status.dataStatus ? badge('eligibilityStatus', status.dataStatus) : '') + (s.eligibilityLocked ? ' <span class="badge b-brand">잠김</span>' : '') + '</span></div>' +
			(s.postingSchoolName ? '<p class="field-help">공고를 올린 대학: ' + esc(s.postingSchoolName) + ' (참고용이며 대상 학교로 쓰지 않습니다)</p>' : '') +
			(suggestion ? '<div class="notice neutral" data-e="suggestion">교내 공고인데 원문에서 대상 학교를 확인하지 못했습니다. 게시 대학: <b>' + esc(suggestion.school.name) +
				'</b>. 대상 학교로 지정할까요? <button type="button" class="btn btn-sm" data-e="accept">' + esc(suggestion.school.name) + '로 지정</button>' +
				'<br><span class="text-sm">누르면 아래 칸에 채워지고, 저장해야 적용됩니다. 다른 학교 학생도 받는 공고라면 직접 고르세요.</span></div>' : '') +
			'<div class="form-grid"><div class="form-field"><label>대상 학교 범위</label><select class="select" data-e="scope">' + options('targetSchoolScope', target.scope) + '</select></div>' +
			'<div class="form-field wide" data-e="picker"><label>대상 학교</label><div class="badges" data-e="chips"></div>' +
				'<div class="actions"><input class="input" data-e="keyword" type="search" placeholder="학교 이름 검색">' +
				'<button type="button" class="btn btn-sm" data-e="search">검색</button></div><div class="actions" data-e="results"></div></div>' +
			'<div class="form-field wide"><label>근거 문장</label><textarea class="textarea" data-e="evidence" maxlength="2000" placeholder="공고 문장을 그대로 붙여 넣으세요">' + esc(initial.evidence) + '</textarea>' +
				'<span class="field-help">일부 대학과 전국 대학은 근거 문장이 있어야 검수를 완료할 수 있습니다.</span></div>' +
			'<div class="form-field wide"><label class="check"><input type="checkbox" data-e="completed"> 원문을 확인했고 자격 정보 검수를 완료합니다</label>' +
				'<span class="field-help">대상 학교와 모든 조건의 단위를 확인한 뒤 고르세요. 통합 공고는 원문의 전형이 빠짐없이 들어갔는지도 확인하세요. 고르지 않고 내용만 바꾸면 "확인 필요" 상태가 됩니다.</span></div>' +
			'<div class="form-field wide" data-e="noRestrictionsBox"><label>자격 제한이 없다는 근거 문장</label><textarea class="textarea" data-e="noRestrictions" maxlength="2000">' + esc(status.noRestrictionsEvidence || '') + '</textarea>' +
				'<span class="field-help">전국 대학 대상이고 필수 조건이 없을 때만 필요합니다.</span></div>' +
			(s.eligibilityLocked ? '<div class="form-field wide"><label class="check"><input type="checkbox" data-e="unlock"> 자동 수집 값으로 되돌리기</label>' +
				'<span class="field-help">잠금을 풀고 상태를 미검증으로 바꿉니다. 지금 값은 남아 있다가 다음 동기화나 재파싱 때 덮입니다.</span></div>' : '') + '</div>';
		const q = name => slot.querySelector('[data-e="' + name + '"]');

		function refresh() {
			q('picker').hidden = q('scope').value !== 'SPECIFIC';
			if (suggestion) q('suggestion').hidden = q('scope').value !== 'UNKNOWN';
			const unlock = q('unlock');
			if (unlock) q('completed').disabled = unlock.checked;
			if (unlock && unlock.checked) q('completed').checked = false;
			q('noRestrictionsBox').hidden = !(q('completed').checked && q('scope').value === 'NATIONWIDE');
			q('chips').innerHTML = schools.size ? [...schools].map(([id, name]) => '<span class="badge b-info">' + esc(name) +
				' <button type="button" class="btn-link" data-school-remove="' + id + '" aria-label="' + esc(name) + ' 빼기">×</button></span>').join('')
				: '<span class="text-muted text-sm">고른 학교가 없습니다.</span>';
		}
		async function search() {
			const keyword = q('keyword').value.trim();
			if (!keyword) return;
			try {
				const found = await api('/api/v1/universities/search?keyword=' + encodeURIComponent(keyword));
				q('results').innerHTML = found.length ? found.map(x => '<button type="button" class="btn btn-sm" data-school-add="' + x.id + '" data-name="' + esc(x.name) + '">+ ' +
					esc(x.name) + (x.region ? ' (' + esc(x.region) + ')' : '') + '</button>').join('') : '<span class="text-muted text-sm">학교 목록에 없습니다.</span>';
			} catch (error) {
				ui.toast(WC.errorText(error), 'error');
			}
		}
		slot.onchange = refresh;
		slot.onclick = event => {
			const add = event.target.closest('[data-school-add]'), remove = event.target.closest('[data-school-remove]');
			if (add) schools.set(Number(add.dataset.schoolAdd), add.dataset.name);
			if (remove) schools.delete(Number(remove.dataset.schoolRemove));
			if (add || remove) refresh();
		};
		if (suggestion) q('accept').onclick = () => {
			q('scope').value = 'SPECIFIC';
			schools.clear();
			schools.set(suggestion.school.id, suggestion.school.name);
			if (!q('evidence').value.trim()) q('evidence').value = suggestion.evidence;
			refresh();
		};
		q('search').onclick = search;
		q('keyword').onkeydown = event => {
			if (event.key !== 'Enter') return;
			event.preventDefault();
			if (!event.isComposing) search();
		};
		refresh();

		const read = () => ({scope: q('scope').value, ids: q('scope').value === 'SPECIFIC' ? [...schools.keys()] : [], evidence: q('evidence').value.trim()});
		const sorted = value => JSON.stringify([value.scope, value.ids.slice().sort((a, b) => a - b), value.evidence]);
		const targetChanged = () => sorted(read()) !== sorted(initial);
		const editor = {
			/** 바꾼 것만 보낸다. 아무것도 안 바꿨으면 undefined 이고 서버는 저장된 값을 유지한다. */
			payload() {
				const now = read(), result = {};
				if (targetChanged()) Object.assign(result, {targetSchoolScope: now.scope, targetSchoolIds: now.ids, targetSchoolEvidence: textOrNull(now.evidence)});
				if (q('completed').checked) Object.assign(result, {reviewCompleted: true, noRestrictionsEvidence: textOrNull(q('noRestrictions').value)});
				if (q('unlock') && q('unlock').checked) result.locked = false;
				return Object.keys(result).length ? result : undefined;
			},
			problem: () => q('scope').value === 'SPECIFIC' && !schools.size ? {el: q('keyword'), message: '대상 학교를 하나 이상 고르세요.'} : null,
			/** 저장 전 비교 표의 행 [항목, 이전, 이후, 키]. */
			diffRows() {
				const now = read(), rows = [];
				const text = (scope, names) => label('targetSchoolScope', scope) + (names.length ? ': ' + names.join(', ') : '');
				const before = text(initial.scope, initialNames), after = text(now.scope, now.scope === 'SPECIFIC' ? [...schools.values()] : []);
				if (before !== after) rows.push(['대상 학교', before, after, 'targetSchool']);
				if (now.evidence !== initial.evidence) rows.push(['대상 학교 근거 문장', initial.evidence || '(비어 있음)', now.evidence || '(비어 있음)', 'targetSchoolEvidence']);
				if (q('completed').checked) rows.push(['자격 검수', label('eligibilityStatus', status.dataStatus, '미검증'), '검수 완료(잠금 켜짐)', 'reviewCompleted']);
				if (q('unlock') && q('unlock').checked) rows.push(['자격 정보 잠금', '잠김', '해제(다음 수집부터 자동 수집 값으로 덮어씀)', 'eligibilityLocked']);
				return rows;
			}
		};
		editors.set(slot, editor);
		return editor;
	}

	const editorIn = form => {
		const slot = form && form.querySelector('[data-eligibility-slot]');
		return slot ? editors.get(slot) || null : null;
	};

	/** 서버가 알려 준 검수 차단 이유와 조건 오류 위치를 문구에 붙이고 해당 칸을 표시한다. */
	function describeServerError(form, error) {
		const data = error && error.data;
		if (!data || typeof data !== 'object') return error;
		if (Array.isArray(data.reasons)) error.message += ' ' + data.reasons.join(' ');
		// 선발 일정 오류에도 index·field 가 있다. reason 은 조건 오류에만 있다.
		if (data.reason && Number.isInteger(data.index)) {
			const row = form.querySelectorAll('[data-kind="condition"]')[data.index];
			const el = row && (row.querySelector('[data-c="' + data.field + '"]') || row.querySelector('[data-field="' + data.field + '"]'));
			if (el) el.classList.add('is-invalid');
			error.message = (data.index + 1) + '번째 조건: ' + data.reason;
		}
		return error;
	}

	WC.eligibility = {criterionHtml, readCriterion, bindCriterion, routeHtml, readRoute, bindRoutes, conditionBoxHtml, detailHtml, mount, editorIn, describeServerError};
})(window);
