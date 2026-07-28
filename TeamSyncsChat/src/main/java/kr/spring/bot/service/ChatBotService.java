package kr.spring.bot.service;

import java.util.List;
import java.util.Set;

import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import kr.spring.bot.vo.RagContextBlock;

/**
 * 챗봇의 팀 채팅 관련 처리를 전담하는 서비스.
 * 채팅 RAG 검색 및 프롬프트 블록([참고할 만한 과거 대화 - 우리 팀 채팅]) 생성을 담당한다.
 *
 * 실제 색인/검색 로직(ChatIndexingService)은 그대로 감싸서 사용하고,
 * 여기서는 "챗봇 답변을 위해 무엇을, 어떤 형태로 프롬프트에 넣을지"만 책임진다.
 */
@Service
public class ChatBotService {

	private static final String CONTEXT_HEADER = "[참고할 만한 과거 대화 - 우리 팀 채팅]\n";
	private static final String NOT_FOUND_TEXT = "(관련된 채팅 기록을 찾지 못함)\n\n";

	// "멘션/맨션/언급" 질문이면 이름을 파싱하지 않고 로그인 사용자 본인이 멘션된 메시지만
	// 직접 조회해서 답한다(내 카드 패턴과 동일). 특정 타인 이름을 대도 본인 기준으로만 답함.
	private static final String MENTION_HEADER = "[내가(질문자) 멘션된 메시지]\n";
	private static final Set<String> MENTION_KEYWORDS = Set.of("멘션", "맨션", "언급");

	private final ChatIndexingService chatIndexingService;

	public ChatBotService(ChatIndexingService chatIndexingService) {
		this.chatIndexingService = chatIndexingService;
	}

	// 멘션 관련 질문인지 판별 (공백 제거 후 멘션 키워드 포함 여부).
	private boolean isMentionQuery(String message) {
		String normalized = message.replaceAll("\\s+", "");
		return MENTION_KEYWORDS.stream().anyMatch(normalized::contains);
	}

	/**
	 * 채팅 RAG 검색 후, 프롬프트에 바로 붙일 수 있는 블록 텍스트와 이번에 근거로 쓴
	 * message_num 목록을 함께 반환한다. 검색 결과가 없으면 "관련 기록을 찾지 못함"으로
	 * 명시해서, 모델이 빈 자료를 있는 것처럼 지어내지 못하게 한다.
	 */
	public RagContextBlock buildContextBlock(long team_num, long user_num, String message) {
		// "내가 멘션된 거 있어?"처럼 멘션 질문이면, 의미검색 대신 로그인 사용자가 멘션된
		// 메시지를 CHAT_MENTION에서 직접 조회해 답한다(이름 파싱 없이 본인 기준으로만).
		if (isMentionQuery(message)) {
			return buildMyMentionsContextBlock(team_num, user_num);
		}

		List<Document> related = chatIndexingService.search(team_num, message);
		StringBuilder sb = new StringBuilder(CONTEXT_HEADER);
		if (!related.isEmpty()) {
			sb.append(ChatIndexingService.toContextText(related)).append("\n\n");
			sb.append("(검색된 채팅: ").append(related.size()).append("건)");
			if (related.size() >= ChatIndexingService.TOP_K) {
				sb.append(" - 관련도 상위 ").append(ChatIndexingService.TOP_K)
						.append("건까지만 가져온 결과라 실제로는 더 있을 수 있습니다.");
			}
			sb.append("\n\n");
		} else {
			sb.append(NOT_FOUND_TEXT);
		}
		List<Long> refIds = related.stream()
				.map(d -> d.getMetadata().get("message_num"))
				.filter(v -> v instanceof Number)
				.map(v -> ((Number) v).longValue())
				.toList();
		return new RagContextBlock(sb.toString(), refIds);
	}

	// "내가 멘션된 메시지" 전용 블록. CHAT_MENTION을 로그인 사용자 기준으로 직접 조회한
	// 결과라 이름 파싱이 필요 없고, 최근 것부터 최대 20건이 정확히 담긴다.
	// 모델이 이 목록만 근거로 답하고 없는 걸 지어내지 않도록 안내 문구를 함께 넣는다.
	private RagContextBlock buildMyMentionsContextBlock(long team_num, long user_num) {
		List<Document> mentions = chatIndexingService.searchMyMentions(team_num, user_num);

		StringBuilder sb = new StringBuilder(MENTION_HEADER);
		sb.append("(아래는 질문자 본인이 멘션된 채팅 메시지를 최근 것부터 직접 조회한 결과입니다. ")
				.append("각 줄은 \"[전송시각] 보낸사람: 내용 (멘션: 이름들)\" 형식이며, 이 목록만 근거로 답하세요. ")
				.append("여기에 없으면 최근에 멘션되지 않은 것으로 답하고, 없는 내용을 지어내지 마세요.)\n\n");

		if (!mentions.isEmpty()) {
			sb.append(ChatIndexingService.toContextText(mentions)).append("\n\n");
			sb.append("(내가 멘션된 메시지: ").append(mentions.size()).append("건, 최근 30일·최대 20건)\n\n");
		} else {
			sb.append("(최근 30일 동안 회원님이 멘션된 메시지가 없습니다.)\n\n");
		}

		List<Long> refIds = mentions.stream()
				.map(d -> d.getMetadata().get("message_num"))
				.filter(v -> v instanceof Number)
				.map(v -> ((Number) v).longValue())
				.toList();
		return new RagContextBlock(sb.toString(), refIds);
	}

	// BOT_LOG.source_refs로 저장해둔 message_num들이 지금도 Chroma에 전부 남아있는지 확인.
	public boolean existsAll(long team_num, List<Long> messageNums) {
		return messageNums.stream().allMatch(messageNum -> chatIndexingService.exists(team_num, messageNum));
	}
}