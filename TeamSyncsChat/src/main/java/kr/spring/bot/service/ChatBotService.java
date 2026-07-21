package kr.spring.bot.service;

import java.util.List;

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

	private final ChatIndexingService chatIndexingService;

	public ChatBotService(ChatIndexingService chatIndexingService) {
		this.chatIndexingService = chatIndexingService;
	}

	/**
	 * 채팅 RAG 검색 후, 프롬프트에 바로 붙일 수 있는 블록 텍스트와 이번에 근거로 쓴
	 * message_num 목록을 함께 반환한다. 검색 결과가 없으면 "관련 기록을 찾지 못함"으로
	 * 명시해서, 모델이 빈 자료를 있는 것처럼 지어내지 못하게 한다.
	 */
	public RagContextBlock buildContextBlock(long team_num, String message) {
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

	// BOT_LOG.source_refs로 저장해둔 message_num들이 지금도 Chroma에 전부 남아있는지 확인.
	public boolean existsAll(long team_num, List<Long> messageNums) {
		return messageNums.stream().allMatch(messageNum -> chatIndexingService.exists(team_num, messageNum));
	}
}