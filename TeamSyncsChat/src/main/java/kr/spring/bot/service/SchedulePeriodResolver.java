package kr.spring.bot.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * 챗봇 질문에서 "오늘/내일/어제/이번주/다음주/지난주/이번달/다음달/지난달" 같은
 * 상대적 기간 표현을 감지해서, 실제 날짜 범위(from ~ toExclusive)로 계산해준다.
 *
 * 일정 검색은 의미(semantic) 유사도 기반이라 "이번 주 일정 알려줘" 같은 날짜 질문에
 * 약하다(문장이 비슷한 일정을 뽑을 뿐, 실제로 그 주에 걸치는 일정을 뽑지 못함).
 * 그래서 기간 표현이 감지되면 벡터 검색 대신 SCHEDULE 테이블을 해당 날짜 범위로
 * 직접 조회하도록, 그 "날짜 범위 계산"만 여기서 담당한다.
 *
 * 주(week)는 프롬프트 규칙과 동일하게 "월요일 ~ 일요일" 기준으로 계산한다.
 */
public final class SchedulePeriodResolver {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

	private SchedulePeriodResolver() {
	}

	/**
	 * 감지된 기간. from(하한, 포함) ~ toExclusive(상한, 미포함)의 반열린 구간이며
	 * SCHEDULE 기간 겹침 조회(selectScheduleEventListByPeriod)에 그대로 넘길 수 있다.
	 */
	public record Period(LocalDate from, LocalDate toExclusive, String label) {

		// 기간 겹침 조회 하한(S.END_DATE > start_date 비교에 쓰임)
		public String fromStr() {
			return from.format(DATE);
		}

		// 기간 겹침 조회 상한(exclusive, S.START_DATE < end_date 비교에 쓰임)
		public String toExclusiveStr() {
			return toExclusive.format(DATE);
		}

		// 사람이 읽을 표시용 범위(상한은 미포함이므로 하루 빼서 마지막 날로 보여줌)
		public String displayRange() {
			LocalDate lastInclusive = toExclusive.minusDays(1);
			if (from.equals(lastInclusive)) {
				return from.format(DATE);
			}
			return from.format(DATE) + " ~ " + lastInclusive.format(DATE);
		}
	}

	/**
	 * 질문에서 기간 표현을 찾으면 해당 Period를, 없으면 Optional.empty()를 반환한다.
	 * 더 구체적인 표현(주/달)을 날짜 단위(오늘/내일)보다 먼저 검사한다.
	 */
	public static Optional<Period> resolve(String message, LocalDate today) {
		if (message == null || message.isBlank()) {
			return Optional.empty();
		}
		String n = message.replaceAll("\\s+", "");

		LocalDate monday = today.with(DayOfWeek.MONDAY);   // 이번 주 월요일
		LocalDate firstOfMonth = today.withDayOfMonth(1);  // 이번 달 1일

		// --- 주(week) 단위 ---
		if (n.contains("지난주") || n.contains("저번주") || n.contains("전주")) {
			return period(monday.minusWeeks(1), monday, "지난주");
		}
		if (n.contains("다음주") || n.contains("담주") || n.contains("차주")) {
			return period(monday.plusWeeks(1), monday.plusWeeks(2), "다음주");
		}
		if (n.contains("이번주") || n.contains("금주")) {
			return period(monday, monday.plusWeeks(1), "이번주");
		}

		// --- 달(month) 단위 ---
		if (n.contains("지난달") || n.contains("저번달") || n.contains("전월")) {
			return period(firstOfMonth.minusMonths(1), firstOfMonth, "지난달");
		}
		if (n.contains("다음달") || n.contains("담달") || n.contains("내달")) {
			return period(firstOfMonth.plusMonths(1), firstOfMonth.plusMonths(2), "다음달");
		}
		if (n.contains("이번달") || n.contains("금월")) {
			return period(firstOfMonth, firstOfMonth.plusMonths(1), "이번달");
		}

		// --- 일(day) 단위 --- ("모레"가 "내일"보다, "내일/어제"가 "오늘"보다 먼저)
		if (n.contains("모레")) {
			return period(today.plusDays(2), today.plusDays(3), "모레");
		}
		if (n.contains("내일")) {
			return period(today.plusDays(1), today.plusDays(2), "내일");
		}
		if (n.contains("어제")) {
			return period(today.minusDays(1), today, "어제");
		}
		if (n.contains("오늘")) {
			return period(today, today.plusDays(1), "오늘");
		}

		return Optional.empty();
	}

	private static Optional<Period> period(LocalDate from, LocalDate toExclusive, String label) {
		return Optional.of(new Period(from, toExclusive, label));
	}
}
