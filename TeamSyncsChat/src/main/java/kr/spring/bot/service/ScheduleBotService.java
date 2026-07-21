package kr.spring.bot.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import kr.spring.bot.vo.RagContextBlock;
import kr.spring.team.service.TeamService;
import kr.spring.team.vo.TeamVO;

/**
 * 챗봇의 캘린더/일정 관련 처리를 전담하는 서비스.
 * - 애매한 "일정 현황" 질문에 대한 되묻기 게이트 (LLM 호출 없이 결정론적으로 처리)
 * - 일정 RAG 검색 및 프롬프트 블록([참고할 만한 자료 - 우리 팀 일정]) 생성
 *
 * 실제 색인/검색 로직(ScheduleIndexingService)은 그대로 감싸서 사용하고,
 * 여기서는 "챗봇 답변을 위해 무엇을, 어떤 형태로 프롬프트에 넣을지"만 책임진다.
 * (KanbanBotService와 같은 구조를 그대로 따름)
 */
@Service
public class ScheduleBotService {

	private static final String CONTEXT_HEADER = "[참고할 만한 자료 - 우리 팀 일정]\n";
	private static final String NOT_FOUND_TEXT = "(관련된 일정을 찾지 못함)\n\n";

	// "일정/캘린더" 관련 질문임을 나타내는 단어
	private static final Set<String> SCHEDULE_CONTEXT_KEYWORDS = Set.of("일정", "캘린더", "스케줄");
	// "현황을 알려줘" 류의 포괄적인 표현 (범위가 특정 안 됨)
	private static final Set<String> VAGUE_STATUS_KEYWORDS = Set.of("현황", "상태", "어때", "뭐있어", "뭐 있어", "어떻게돼", "어떻게 돼");
	// 이 중 하나라도 있으면 이미 범위가 좁혀진 질문으로 보고 되묻지 않음
	private static final Set<String> SPECIFIC_SCOPE_KEYWORDS = Set.of(
			"오늘", "내일", "이번주", "이번 주", "다음주", "다음 주", "지난주", "지난 주",
			"예정", "진행중", "진행 중", "종료", "끝난", "지난",
			"마감", "기한", "임박", "가까운", "곧",
			"언제", "몇개", "몇 개", "전체", "전부"
	);
	// "내 일정/내 캘린더"처럼 자기 자신 기준으로 범위를 좁힌 질문임을 나타내는 표현.
	// "내용" 같은 단어 안의 "내"까지 잡히지 않도록, 공백으로 나눈 토큰이 정확히 일치할 때만 인정한다.
	private static final Set<String> PERSONAL_SCOPE_TOKENS = Set.of("내", "내가", "나의", "내꺼", "제가", "저의");

	private static final String CLARIFY_MESSAGE =
			"전체 일정 현황을 원하시나요, 아니면 특정 기간(오늘/이번주/다음주)이나 "
			+ "진행 상태(예정/진행중/종료) 기준으로 보고 싶으신가요? 알려주시면 그에 맞게 정리해드릴게요 🙂";

	private final ScheduleIndexingService scheduleIndexingService;
	private final TeamService teamService;

	public ScheduleBotService(ScheduleIndexingService scheduleIndexingService, TeamService teamService) {
		this.scheduleIndexingService = scheduleIndexingService;
		this.teamService = teamService;
	}

	/**
	 * 질문이 "일정 현황 알려줘"처럼 범위가 애매하면, LLM 호출 없이 바로
	 * 되물을 문구를 반환한다. 범위가 이미 충분히 좁혀졌거나(구체적 기간/상태, 팀 이름 언급)
	 * 일정과 무관한 질문이면 빈 Optional을 반환해서 정상적으로 RAG 답변 흐름을 타게 한다.
	 */
	public Optional<String> tryClarify(String message, long team_num) {
		if (isVagueScheduleStatusQuery(message, team_num)) {
			return Optional.of(CLARIFY_MESSAGE);
		}
		return Optional.empty();
	}

	private boolean isVagueScheduleStatusQuery(String message, long team_num) {
		String normalized = message.replaceAll("\\s+", "");
		boolean hasScheduleContext = SCHEDULE_CONTEXT_KEYWORDS.stream().anyMatch(normalized::contains);
		boolean hasVagueWord = VAGUE_STATUS_KEYWORDS.stream()
				.anyMatch(k -> normalized.contains(k.replaceAll("\\s+", "")));
		boolean hasSpecificScope = SPECIFIC_SCOPE_KEYWORDS.stream()
				.anyMatch(k -> normalized.contains(k.replaceAll("\\s+", "")))
				|| hasPersonalScope(message);

		// 팀 이름을 콕 집어 언급했으면 "이 팀 전체를 보여달라"는 명확한 의사로 보고
		// 되묻지 않고 바로 답변 (= hasSpecificScope로 취급)
		boolean mentionsTeamName = false;
		if (!hasSpecificScope) {
			TeamVO team = teamService.selectTeamByNum(team_num);
			if (team != null && team.getTeam_name() != null && !team.getTeam_name().isBlank()) {
				String normalizedTeamName = team.getTeam_name().replaceAll("\\s+", "");
				mentionsTeamName = normalized.contains(normalizedTeamName);
			}
		}

		return hasScheduleContext && hasVagueWord && !hasSpecificScope && !mentionsTeamName;
	}

	// "내 일정 현황"처럼 자기 자신 기준으로 물었는지 확인.
	// normalized(공백 제거) 문자열에 substring으로 검사하면 "내용" 같은 단어의 "내"까지
	// 걸려서 오탐이 나므로, 원문을 공백 기준으로 토큰화해서 정확히 일치하는 경우만 인정한다.
	private boolean hasPersonalScope(String message) {
		for (String token : message.trim().split("\\s+")) {
			if (PERSONAL_SCOPE_TOKENS.contains(token)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 일정 RAG 검색 후, 프롬프트에 바로 붙일 수 있는 블록 텍스트와 이번에 근거로 쓴
	 * schedule_num 목록을 함께 반환한다. 검색 결과가 없으면 "관련 일정을 찾지 못함"으로
	 * 명시해서, 모델이 빈 자료를 있는 것처럼 지어내지 못하게 한다.
	 */
	public RagContextBlock buildContextBlock(long team_num, String message) {
		// "이번주/오늘/다음달" 같은 날짜 기반 질문이면, 의미검색 대신 SCHEDULE 테이블을
		// 해당 날짜 범위로 직접 조회한다. 의미검색은 "이번 주 일정 알려줘"라는 문장과
		// 텍스트가 비슷한 일정을 top-5로 뽑을 뿐, 실제로 그 주에 걸치는 일정을 못 뽑아서
		// "요청하신 기간에 해당하는 일정을 찾지 못했어요"라고 잘못 답하는 문제가 있었음.
		Optional<SchedulePeriodResolver.Period> period =
				SchedulePeriodResolver.resolve(message, LocalDate.now());
		if (period.isPresent()) {
			return buildPeriodContextBlock(team_num, period.get());
		}

		List<Document> related = scheduleIndexingService.search(team_num, message);
		StringBuilder sb = new StringBuilder(CONTEXT_HEADER);
		if (!related.isEmpty()) {
			sb.append(ScheduleIndexingService.toContextText(related)).append("\n\n");
			sb.append("(검색된 일정: ").append(related.size()).append("건)");
			if (related.size() >= ScheduleIndexingService.TOP_K) {
				sb.append(" - 관련도 상위 ").append(ScheduleIndexingService.TOP_K)
						.append("건까지만 가져온 결과라 실제로는 더 있을 수 있습니다. ")
						.append("정확한 전체 현황은 캘린더 화면에서 직접 확인해 주세요.");
			}
			sb.append("\n\n");
		} else {
			sb.append(NOT_FOUND_TEXT);
		}
		List<Long> refIds = related.stream()
				.map(d -> d.getMetadata().get("schedule_num"))
				.filter(v -> v instanceof Number)
				.map(v -> ((Number) v).longValue())
				.toList();
		return new RagContextBlock(sb.toString(), refIds);
	}

	// 날짜 기반 질문(오늘/이번주/다음달 등) 전용 블록.
	// SCHEDULE 테이블을 해당 날짜 범위와 겹치는 일정으로 직접 조회한 결과라, top-K 잘림 없이
	// 그 기간의 "전체" 일정이다. 프롬프트에 "이건 잘리지 않은 정확한 전체"임을 명시해서,
	// 모델이 range 밖 일정까지 끌어오거나 반대로 있는 일정을 빠뜨리지 않게 한다.
	private RagContextBlock buildPeriodContextBlock(long team_num, SchedulePeriodResolver.Period period) {
		List<Document> events =
				scheduleIndexingService.searchByPeriod(team_num, period.fromStr(), period.toExclusiveStr());

		StringBuilder sb = new StringBuilder(CONTEXT_HEADER);
		sb.append("(아래는 '").append(period.label()).append("'(").append(period.displayRange())
				.append(") 기간과 겹치는 일정을 캘린더에서 직접 조회한 결과입니다. ")
				.append("이 기간의 전체 일정이며 관련도 상위 N건으로 잘리지 않은 정확한 목록입니다. ")
				.append("아래 항목은 모두 이 기간에 해당하므로 그대로 사용하고, 여기에 없는 일정은 ")
				.append("이 기간에 없는 것으로 답하세요.)\n\n");

		if (!events.isEmpty()) {
			sb.append(ScheduleIndexingService.toContextText(events)).append("\n\n");
			sb.append("(해당 기간 일정: ").append(events.size()).append("건)\n\n");
		} else {
			sb.append("(해당 기간에 등록된 일정이 없습니다.)\n\n");
		}

		List<Long> refIds = events.stream()
				.map(d -> d.getMetadata().get("schedule_num"))
				.filter(v -> v instanceof Number)
				.map(v -> ((Number) v).longValue())
				.toList();
		return new RagContextBlock(sb.toString(), refIds);
	}

	// BOT_LOG.source_refs로 저장해둔 schedule_num들이 지금도 Chroma에 전부 남아있는지 확인.
	public boolean existsAll(long team_num, List<Long> scheduleNums) {
		return scheduleNums.stream().allMatch(scheduleNum -> scheduleIndexingService.exists(team_num, scheduleNum));
	}
}
