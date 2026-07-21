package kr.spring.bot.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import kr.spring.calendar.dao.CalendarMapper;
import kr.spring.calendar.vo.CalendarEventVO;
import lombok.extern.slf4j.Slf4j;

/**
 * 팀 캘린더/일정(SCHEDULE)을 Chroma 벡터스토어에 색인/검색하는 서비스.
 * BOT_LOG, 채팅, 칸반과 같은 Chroma 컬렉션을 쓰지만 metadata의 "source"="schedule"으로 구분.
 *
 * 별도의 SQL을 새로 만들지 않고, 캘린더 화면이 실제로 쓰는
 * CalendarMapper.selectScheduleEventList(team_num)를 그대로 재사용한다
 * (SCHEDULE.status=1인 활성 일정만 내려오고, start/end는 이미
 * 'YYYY-MM-DD' 또는 'YYYY-MM-DD"T"HH24:MI:SS' 문자열로 포맷돼서 온다).
 *
 * 일정은 칸반 카드처럼 고정된 상태 컬럼이 없어서, 색인 시점의 현재 시각과
 * 시작/종료 일시를 비교해 "예정/진행중/종료" 상태를 그때그때 계산해 넣는다.
 *
 * [주의] Chroma의 filterExpression(team_num == ...)만으로는 다른 팀 데이터가
 * 새어 들어오는 사고가 반복적으로 있었어서, similaritySearch 이후 자바 코드에서
 * team_num을 한 번 더 검증하는 안전망을 둔다.
 */
@Slf4j
@Service
public class ScheduleIndexingService {

	// ScheduleBotService에서 "결과 건수가 상한에 닿았는지" 판단할 때 같이 참조하므로
	// package-private으로 둠 (검색 결과가 TOP_K건이면 더 있을 수 있다는 신호로 씀).
	static final int TOP_K = 5;
	private static final double SIMILARITY_THRESHOLD = 0.0;

	// 화면(챗봇 답변)에 보여줄 시간 포맷. DB에서 내려오는 "YYYY-MM-DD"T"HH24:MI:SS" 같은
	// ISO 스타일 원본 문자열을 그대로 노출하면 어색해서(예: 2026-07-10T09:00:00),
	// 색인 시점에 사람이 읽기 편한 형태로 바꿔서 저장한다.
	private static final DateTimeFormatter DISPLAY_DATETIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
	private static final DateTimeFormatter DISPLAY_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

	private final VectorStore vectorStore;
	private final CalendarMapper calendarMapper;

	public ScheduleIndexingService(VectorStore vectorStore, CalendarMapper calendarMapper) {
		this.vectorStore = vectorStore;
		this.calendarMapper = calendarMapper;
	}

	// 해당 팀의 활성 일정 전체를 색인
	public int indexTeamSchedules(long team_num) {
		List<CalendarEventVO> events = calendarMapper.selectScheduleEventList(team_num);

		List<Document> docs = events.stream()
				.map(this::toScheduleDocument)
				.toList();

		if (!docs.isEmpty()) {
			vectorStore.add(docs);
		}
		log.info("[RAG] 일정 색인 완료: team_num={}, {}건", team_num, docs.size());
		return docs.size();
	}

	// CalendarEventVO 하나를 프롬프트/색인용 Document로 변환.
	// 색인(indexTeamSchedules)과 기간 직접조회(searchByPeriod)가 동일한 텍스트 형식을
	// 쓰도록 한 곳에 모아둔다 - 챗봇이 두 경로에서 온 일정을 같은 형태로 인용할 수 있게.
	private Document toScheduleDocument(CalendarEventVO event) {
		String statusLabel = resolveStatusLabel(event.getStart(), event.getEnd());
		String category = (event.getCategory() != null && !event.getCategory().isBlank())
				? event.getCategory() : "미분류";
		String content = (event.getContent() != null && !event.getContent().isBlank())
				? event.getContent() : "(내용 없음)";

		String text = String.format(
				"[팀 일정] %s\n상태: %s\n기간: %s ~ %s\n분류: %s\n내용: %s",
				event.getTitle(),
				statusLabel,
				formatForDisplay(event.getStart()),
				formatForDisplay(event.getEnd()),
				category,
				content
		);

		return new Document(
				"schedule-" + event.getSchedule_num(),
				text,
				Map.of(
						"team_num", event.getTeam_num(),
						"schedule_num", event.getSchedule_num(),
						"source", "schedule"
				)
		);
	}

	// "이번주/오늘/다음달" 같은 날짜 기반 질문 처리용: 의미검색이 아니라 SCHEDULE 테이블을
	// [startDate, endExclusive) 범위와 겹치는 일정으로 직접 조회한다. 벡터스토어에 add하지
	// 않고, 프롬프트에 넣을 Document 목록만 만들어 돌려준다(검색 결과가 아니라 "그 기간의
	// 전체 일정"이므로 top-K 잘림 없이 정확). 겹침 판정은 캘린더 화면이 쓰는 쿼리와 동일하다.
	public List<Document> searchByPeriod(long team_num, String startDate, String endExclusive) {
		List<CalendarEventVO> events =
				calendarMapper.selectScheduleEventListByPeriod(team_num, startDate, endExclusive);
		List<Document> docs = events.stream()
				.map(this::toScheduleDocument)
				.toList();
		log.info("[RAG 일정-기간조회] team_num={}, {} ~ {}(exclusive), {}건",
				team_num, startDate, endExclusive, docs.size());
		return docs;
	}

	// 일정 1건 삭제(등록 취소) 시 벡터DB에서도 함께 제거
	public void deleteSchedule(long schedule_num) {
		vectorStore.delete(List.of("schedule-" + schedule_num));
		log.info("[RAG] 일정 삭제로 인한 색인 정리: schedule_num={}", schedule_num);
	}

	// 시작/종료 일시와 현재 시각을 비교해 상태 라벨을 계산.
	// start/end는 CalendarMapper 쿼리에서 'YYYY-MM-DD'(종일) 또는
	// 'YYYY-MM-DD"T"HH24:MI:SS'(시간 지정) 문자열로 내려온다.
	private String resolveStatusLabel(String start, String end) {
		LocalDateTime now = LocalDateTime.now();
		LocalDateTime startDt = parseFlexible(start, false);
		LocalDateTime endDt = parseFlexible(end, true);

		if (startDt == null || endDt == null) {
			return "알수없음";
		}
		if (now.isBefore(startDt)) {
			return "예정";
		}
		if (now.isAfter(endDt)) {
			return "종료";
		}
		return "진행중";
	}

	// event.getStart()/getEnd()는 CalendarMapper 쿼리에서 "YYYY-MM-DD"T"HH24:MI:SS"(시간 지정)
	// 또는 "YYYY-MM-DD"(종일) 형태의 원본 문자열로 내려온다. 이 원본을 그대로 색인하면
	// 챗봇이 "2026-07-10T09:00:00"처럼 어색한 포맷을 그대로 답변에 옮겨 적게 되므로,
	// 색인 시점에 사람이 읽기 편한 "2026-07-10 09:00"/"2026-07-10" 형태로 바꿔서 저장한다.
	private String formatForDisplay(String value) {
		if (value == null || value.isBlank()) {
			return "미정";
		}
		try {
			if (value.contains("T")) {
				return LocalDateTime.parse(value).format(DISPLAY_DATETIME_FORMAT);
			}
			return LocalDate.parse(value).format(DISPLAY_DATE_FORMAT);
		} catch (Exception e) {
			log.warn("[RAG] 일정 날짜 표시 포맷 변환 실패, 원본 값 사용: value={}", value);
			return value; // 파싱 실패 시에도 색인 자체가 실패하지 않도록 원본 문자열로 안전하게 대체
		}
	}

	private LocalDateTime parseFlexible(String value, boolean endOfDay) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			if (value.contains("T")) {
				return LocalDateTime.parse(value);
			}
			LocalDate date = LocalDate.parse(value);
			return endOfDay ? date.atTime(23, 59, 59) : date.atStartOfDay();
		} catch (Exception e) {
			log.warn("[RAG] 일정 날짜 파싱 실패: value={}", value);
			return null;
		}
	}

	// 현재 질문과 관련 있는 해당 팀의 일정만 검색
	public List<Document> search(long team_num, String question) {
		List<Document> raw = vectorStore.similaritySearch(
				SearchRequest.builder()
						.query(question)
						.topK(TOP_K)
						.similarityThreshold(SIMILARITY_THRESHOLD)
						.filterExpression("team_num == " + team_num + " AND source == 'schedule'")
						.build()
		);

		// 안전망: Chroma의 filterExpression이 어떤 이유로든 다른 팀 데이터를
		// 걸러내지 못한 경우를 대비해, 자바 코드에서 team_num을 다시 한번 검증.
		List<Document> result = raw.stream()
				.filter(d -> {
					Object tn = d.getMetadata().get("team_num");
					if (!(tn instanceof Number)) {
						log.warn("[RAG 일정검색] team_num metadata 누락/타입이상 문서 제외: id={}", d.getId());
						return false;
					}
					boolean matches = ((Number) tn).longValue() == team_num;
					if (!matches) {
						log.warn("[RAG 일정검색] 다른 팀 문서가 검색에 섞여 들어와 제외함: docTeam={}, 요청팀={}, id={}",
								tn, team_num, d.getId());
					}
					return matches;
				})
				// 안전망 2: 일정이 삭제/비활성화(status!=1)됐는데도 Chroma 벡터가 안 지워진
				// 경우(delete API를 안 거치고 DB를 직접 조작했거나, 색인 정리 훅 누락)를
				// 대비해 실제 DB 기준으로 다시 한번 활성 일정인지 확인한다.
				.filter(d -> {
					Object sn = d.getMetadata().get("schedule_num");
					if (!(sn instanceof Number)) {
						return true; // schedule_num이 없는 경우는 이 체크 대상이 아니므로 통과
					}
					long scheduleNum = ((Number) sn).longValue();
					boolean stillActive = calendarMapper.countActiveSchedule(scheduleNum) > 0;
					if (!stillActive) {
						log.warn("[RAG 일정검색] DB에서 이미 삭제/비활성화된 일정이 검색에 섞여 들어와 제외함 "
								+ "(색인 정리 누락 의심): schedule_num={}", scheduleNum);
						deleteSchedule(scheduleNum); // 자기 치유: 발견한 김에 벡터도 같이 정리
					}
					return stillActive;
				})
				.toList();

		log.info("[RAG 일정검색] 결과={}건 (필터 전 원본={}건)", result.size(), raw.size());
		for (Document d : result) {
			log.info("[RAG 문서-일정] {} | meta={}", d.getText(), d.getMetadata());
		}
		return result;
	}

	// 검색된 일정들을 프롬프트에 넣기 좋은 하나의 텍스트로 합침
	public static String toContextText(List<Document> documents) {
		return documents.stream()
				.map(Document::getText)
				.collect(Collectors.joining("\n---\n"));
	}

	// 특정 일정이 지금도 Chroma에 존재하는지 확인 (BOT_LOG.source_refs 대조용).
	public boolean exists(long team_num, long schedule_num) {
		List<Document> found = vectorStore.similaritySearch(
				SearchRequest.builder()
						.query(String.valueOf(schedule_num))
						.topK(1)
						.similarityThreshold(0.0)
						.filterExpression("team_num == " + team_num + " AND source == 'schedule' AND schedule_num == " + schedule_num)
						.build()
		);
		return !found.isEmpty();
	}
}
