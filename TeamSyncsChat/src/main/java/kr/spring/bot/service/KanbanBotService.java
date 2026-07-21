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
 * 챗봇의 칸반 관련 처리를 전담하는 서비스.
 * - 애매한 "칸반 카드 현황" 질문에 대한 되묻기 게이트 (LLM 호출 없이 결정론적으로 처리)
 * - 칸반 RAG 검색 및 프롬프트 블록([참고할 만한 과거 대화 - 우리 팀 칸반]) 생성
 *
 * 실제 색인/검색 로직(KanbanIndexingService)은 그대로 감싸서 사용하고,
 * 여기서는 "챗봇 답변을 위해 무엇을, 어떤 형태로 프롬프트에 넣을지"만 책임진다.
 */
@Service
public class KanbanBotService {

	private static final String CONTEXT_HEADER = "[참고할 만한 과거 대화 - 우리 팀 칸반]\n";
	private static final String NOT_FOUND_TEXT = "(관련된 칸반 카드를 찾지 못함)\n\n";

	// "칸반/카드" 관련 질문임을 나타내는 단어
	private static final Set<String> KANBAN_CONTEXT_KEYWORDS = Set.of("칸반", "카드", "보드", "태스크");
	// "현황을 알려줘" 류의 포괄적인 표현 (범위가 특정 안 됨)
	private static final Set<String> VAGUE_STATUS_KEYWORDS = Set.of("현황", "상태", "어때", "뭐있어", "뭐 있어", "어떻게돼", "어떻게 돼");
	// 이 중 하나라도 있으면 이미 범위가 좁혀진 질문으로 보고 되묻지 않음
	private static final Set<String> SPECIFIC_SCOPE_KEYWORDS = Set.of(
			"할일", "할 일", "진행중", "진행 중", "검토", "완료", "done", "todo", "doing", "review",
			"담당", "마감", "기한", "언제", "몇개", "몇 개", "오늘", "이번주", "이번 주", "다음주", "다음 주",
			"전체", "전부"
	);
	// "내 카드/내 칸반"처럼 자기 자신 기준으로 범위를 좁힌 질문임을 나타내는 표현.
	// "내용" 같은 단어 안의 "내"까지 잡히지 않도록, 공백으로 나눈 토큰이 정확히 일치할 때만 인정한다.
	private static final Set<String> PERSONAL_SCOPE_TOKENS = Set.of("내", "내가", "나의", "내꺼", "제가", "저의");

	private static final String CLARIFY_MESSAGE =
			"전체 카드 현황을 원하시나요, 아니면 특정 상태(할 일/진행중/검토중/완료)나 "
			+ "특정 담당자 기준으로 보고 싶으신가요? 알려주시면 그에 맞게 정리해드릴게요 🙂";

	private final KanbanIndexingService kanbanIndexingService;
	private final TeamService teamService;

	public KanbanBotService(KanbanIndexingService kanbanIndexingService, TeamService teamService) {
		this.kanbanIndexingService = kanbanIndexingService;
		this.teamService = teamService;
	}

	/**
	 * 질문이 "칸반 카드 현황 알려줘"처럼 범위가 애매하면, LLM 호출 없이 바로
	 * 되물을 문구를 반환한다. 범위가 이미 충분히 좁혀졌거나(구체적 조건, 팀 이름 언급)
	 * 칸반과 무관한 질문이면 빈 Optional을 반환해서 정상적으로 RAG 답변 흐름을 타게 한다.
	 */
	public Optional<String> tryClarify(String message, long team_num) {
		if (isVagueKanbanStatusQuery(message, team_num)) {
			return Optional.of(CLARIFY_MESSAGE);
		}
		return Optional.empty();
	}

	private boolean isVagueKanbanStatusQuery(String message, long team_num) {
		String normalized = message.replaceAll("\\s+", "");
		boolean hasKanbanContext = KANBAN_CONTEXT_KEYWORDS.stream().anyMatch(normalized::contains);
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

		return hasKanbanContext && hasVagueWord && !hasSpecificScope && !mentionsTeamName;
	}

	// "내 칸반 카드 현황"처럼 자기 자신 기준으로 물었는지 확인.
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
	 * 칸반 RAG 검색 후, 프롬프트에 바로 붙일 수 있는 블록 텍스트와 이번에 근거로 쓴
	 * card_num 목록을 함께 반환한다. 검색 결과가 없으면 "관련 카드를 찾지 못함"으로
	 * 명시해서, 모델이 빈 자료를 있는 것처럼 지어내지 못하게 한다.
	 */
	public RagContextBlock buildContextBlock(long team_num, long user_num, String message) {
		// "내 칸반 카드 현황"처럼 담당자 본인 기준 질문이면, 의미검색 대신 KANBAN_CARD를
		// "내가 쓴 카드 OR 내가 담당자인 카드"로 직접 조회한다. 의미검색은 "내 칸반 카드"라는
		// 문장과 텍스트가 비슷한 카드를 top-5로 뽑을 뿐, 실제로 내가 담당인 카드를 못 뽑아서
		// "담당자로 지정된 카드를 찾지 못했어요"라고 잘못 답하는 문제가 있었음.
		if (hasPersonalScope(message)) {
			return buildMyCardsContextBlock(team_num, user_num);
		}

		List<Document> related = kanbanIndexingService.search(team_num, message);
		StringBuilder sb = new StringBuilder(CONTEXT_HEADER);
		if (!related.isEmpty()) {
			sb.append(KanbanIndexingService.toContextText(related)).append("\n\n");
			sb.append("(검색된 카드: ").append(related.size()).append("건)");
			if (related.size() >= KanbanIndexingService.TOP_K) {
				sb.append(" - 관련도 상위 ").append(KanbanIndexingService.TOP_K)
						.append("건까지만 가져온 결과라 실제로는 더 있을 수 있습니다. ")
						.append("정확한 전체 현황은 칸반보드 화면에서 직접 확인해 주세요.");
			}
			sb.append("\n\n");
		} else {
			sb.append(NOT_FOUND_TEXT);
		}
		List<Long> refIds = related.stream()
				.map(d -> d.getMetadata().get("card_num"))
				.filter(v -> v instanceof Number)
				.map(v -> ((Number) v).longValue())
				.toList();
		return new RagContextBlock(sb.toString(), refIds);
	}

	// 담당자 본인 기준 질문(내 카드/내 칸반) 전용 블록.
	// KANBAN_CARD를 myOnly 필터로 직접 조회한 결과라, top-K 잘림 없이 "내 카드 전체"다.
	// 프롬프트에 "이건 잘리지 않은 정확한 전체"임을 명시해서, 모델이 이 목록만 근거로
	// 답하고 없는 카드를 지어내지 않게 한다.
	private RagContextBlock buildMyCardsContextBlock(long team_num, long user_num) {
		List<Document> myCards = kanbanIndexingService.searchMyCards(team_num, user_num);

		StringBuilder sb = new StringBuilder(CONTEXT_HEADER);
		sb.append("(아래는 질문자 본인이 작성했거나 담당자로 지정된 칸반 카드를 칸반보드에서 ")
				.append("직접 조회한 결과입니다. 본인 카드 전체이며 관련도 상위 N건으로 잘리지 않은 ")
				.append("정확한 목록입니다. 이 목록만 근거로 답하고, 여기에 없는 카드는 본인 담당이 ")
				.append("아닌 것으로 답하세요.)\n\n");

		if (!myCards.isEmpty()) {
			sb.append(KanbanIndexingService.toContextText(myCards)).append("\n\n");
			sb.append("(내 카드: ").append(myCards.size()).append("건)\n\n");
		} else {
			sb.append("(본인이 작성했거나 담당자로 지정된 카드가 없습니다.)\n\n");
		}

		List<Long> refIds = myCards.stream()
				.map(d -> d.getMetadata().get("card_num"))
				.filter(v -> v instanceof Number)
				.map(v -> ((Number) v).longValue())
				.toList();
		return new RagContextBlock(sb.toString(), refIds);
	}

	// BOT_LOG.source_refs로 저장해둔 card_num들이 지금도 Chroma에 전부 남아있는지 확인.
	// 하나라도 없어지면(원본 데이터/벡터스토어 리셋 등) 전체를 신뢰할 수 없는 것으로 취급.
	public boolean existsAll(long team_num, List<Long> cardNums) {
		return cardNums.stream().allMatch(cardNum -> kanbanIndexingService.exists(team_num, cardNum));
	}
}