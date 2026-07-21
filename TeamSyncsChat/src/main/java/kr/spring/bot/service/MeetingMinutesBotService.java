package kr.spring.bot.service;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import kr.spring.bot.vo.RagContextBlock;
import kr.spring.team.service.TeamService;
import kr.spring.team.vo.TeamVO;

/**
 * 챗봇의 회의록 관련 처리를 전담하는 서비스.
 * - 애매한 "회의록 뭐있어" 류의 질문에 대한 되묻기 게이트 (LLM 호출 없이 결정론적으로 처리)
 * - 회의록 RAG 검색 및 프롬프트 블록([참고할 만한 자료 - 우리 팀 회의록]) 생성
 *
 * 실제 색인/검색 로직(MeetingMinutesIndexingService)은 그대로 감싸서 사용하고,
 * 여기서는 "챗봇 답변을 위해 무엇을, 어떤 형태로 프롬프트에 넣을지"만 책임진다.
 * (KanbanBotService/ScheduleBotService와 같은 구조를 그대로 따름)
 */
@Service
public class MeetingMinutesBotService {

	private static final String CONTEXT_HEADER = "[참고할 만한 자료 - 우리 팀 회의록]\n";
	private static final String NOT_FOUND_TEXT = "(관련된 회의록을 찾지 못함)\n\n";

	// "회의록/회의" 관련 질문임을 나타내는 단어
	private static final Set<String> MINUTES_CONTEXT_KEYWORDS = Set.of("회의록", "회의", "미팅");
	// "뭐있어" 류의 포괄적인 표현 (범위가 특정 안 됨)
	private static final Set<String> VAGUE_STATUS_KEYWORDS = Set.of(
			"현황", "뭐있어", "뭐 있어", "어떻게돼", "어떻게 돼", "요약해줘", "요약해 줘", "정리해줘", "정리해 줘"
	);
	// 이 중 하나라도 있으면 이미 범위가 좁혀진 질문으로 보고 되묻지 않음
	// (TODO: 실제 회의 제목/날짜 키워드로 좁혀졌는지는 여기서 판단하지 못하므로,
	//  아래 목록은 최소한의 시작점 - 필요에 따라 보완할 것)
	private static final Set<String> SPECIFIC_SCOPE_KEYWORDS = Set.of(
			"오늘", "어제", "이번주", "이번 주", "저번주", "저번 주", "지난주", "지난 주", "다음주", "다음 주",
			"최근", "지난번", "언제", "몇개", "몇 개", "전체", "전부",
			"결정사항", "액션아이템", "액션 아이템", "참석자"
	);
	// "내가 작성한 회의록"처럼 자기 자신 기준으로 범위를 좁힌 질문임을 나타내는 표현.
	// "내용" 같은 단어 안의 "내"까지 잡히지 않도록, 공백으로 나눈 토큰이 정확히 일치할 때만 인정한다.
	private static final Set<String> PERSONAL_SCOPE_TOKENS = Set.of("내", "내가", "나의", "내꺼", "제가", "저의");

	private static final String CLARIFY_MESSAGE =
			"전체 회의록을 원하시나요, 아니면 특정 기간(이번주/지난주)이나 "
			+ "특정 회의 제목/날짜 기준으로 보고 싶으신가요? 알려주시면 그에 맞게 정리해드릴게요 🙂";

	private final MeetingMinutesIndexingService meetingMinutesIndexingService;
	private final TeamService teamService;

	public MeetingMinutesBotService(MeetingMinutesIndexingService meetingMinutesIndexingService, TeamService teamService) {
		this.meetingMinutesIndexingService = meetingMinutesIndexingService;
		this.teamService = teamService;
	}

	/**
	 * 질문이 "회의록 뭐있어"처럼 범위가 애매하면, LLM 호출 없이 바로
	 * 되물을 문구를 반환한다. 범위가 이미 충분히 좁혀졌거나(구체적 기간/제목, 팀 이름 언급)
	 * 회의록과 무관한 질문이면 빈 Optional을 반환해서 정상적으로 RAG 답변 흐름을 타게 한다.
	 */
	public Optional<String> tryClarify(String message, long team_num) {
		if (isVagueMinutesQuery(message, team_num)) {
			return Optional.of(CLARIFY_MESSAGE);
		}
		return Optional.empty();
	}

	private boolean isVagueMinutesQuery(String message, long team_num) {
		String normalized = message.replaceAll("\\s+", "");
		boolean hasMinutesContext = MINUTES_CONTEXT_KEYWORDS.stream().anyMatch(normalized::contains);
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

		return hasMinutesContext && hasVagueWord && !hasSpecificScope && !mentionsTeamName;
	}

	// "내가 작성한 회의록"처럼 자기 자신 기준으로 물었는지 확인.
	private boolean hasPersonalScope(String message) {
		for (String token : message.trim().split("\\s+")) {
			if (PERSONAL_SCOPE_TOKENS.contains(token)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 회의록 RAG 검색 후, 프롬프트에 바로 붙일 수 있는 블록 텍스트와 이번에 근거로 쓴
	 * minutes_num 목록을 함께 반환한다. 검색 결과가 없으면 "관련 회의록을 찾지 못함"으로
	 * 명시해서, 모델이 빈 자료를 있는 것처럼 지어내지 못하게 한다.
	 */
	public RagContextBlock buildContextBlock(long team_num, String message) {
		List<Document> related = meetingMinutesIndexingService.search(team_num, message);
		StringBuilder sb = new StringBuilder(CONTEXT_HEADER);
		if (!related.isEmpty()) {
			sb.append(MeetingMinutesIndexingService.toContextText(related)).append("\n\n");
			sb.append("(검색된 회의록: ").append(related.size()).append("건)");
			if (related.size() >= MeetingMinutesIndexingService.TOP_K) {
				sb.append(" - 관련도 상위 ").append(MeetingMinutesIndexingService.TOP_K)
						.append("건까지만 가져온 결과라 실제로는 더 있을 수 있습니다. ")
						.append("정확한 전체 목록은 회의록 화면에서 직접 확인해 주세요.");
			}
			sb.append("\n\n");
		} else {
			sb.append(NOT_FOUND_TEXT);
		}
		List<Long> refIds = related.stream()
				.map(d -> d.getMetadata().get("minutes_num"))
				.filter(v -> v instanceof Number)
				.map(v -> ((Number) v).longValue())
				.toList();
		return new RagContextBlock(sb.toString(), refIds);
	}

	// BOT_LOG.source_refs로 저장해둔 minutes_num들이 지금도 Chroma에 전부 남아있는지 확인.
	public boolean existsAll(long team_num, List<Long> minutesNums) {
		return minutesNums.stream().allMatch(minutesNum -> meetingMinutesIndexingService.exists(team_num, minutesNum));
	}
}
