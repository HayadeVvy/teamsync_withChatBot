package kr.spring.bot.service;

import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import kr.spring.kanban.dao.KanbanMapper;
import kr.spring.kanban.vo.KanbanAssignVO;
import kr.spring.kanban.vo.KanbanCardVO;
import lombok.extern.slf4j.Slf4j;

/**
 * 칸반 카드를 Chroma 벡터스토어에 색인/검색하는 서비스.
 * BOT_LOG, 채팅과 같은 Chroma 컬렉션을 쓰지만 metadata의 "source"="kanban"으로 구분.
 *
 * 카드는 채팅 메시지처럼 짧은 문장이 아니라 제목/내용/상태/마감일/담당자를 갖는
 * 구조화된 데이터라서, 카드 1건 = Document 1건으로 통째로 색인한다.
 *
 * [주의] Chroma의 filterExpression(team_num == ...)만으로는 다른 팀 데이터가
 * 새어 들어오는 사고가 반복적으로 있었어서, similaritySearch 이후 자바 코드에서
 * team_num을 한 번 더 검증하는 안전망을 둔다. (필터가 어떤 이유로든 걸러내지
 * 못해도, 최종적으로 다른 팀 데이터가 프롬프트에 들어가는 일은 없도록 보장)
 */
@Slf4j
@Service
public class KanbanIndexingService {

	// KanbanBotService에서 "결과 건수가 상한에 닿았는지" 판단할 때 같이 참조하므로
	// package-private으로 둠 (검색 결과가 TOP_K건이면 더 있을 수 있다는 신호로 씀).
	static final int TOP_K = 5;
	private static final double SIMILARITY_THRESHOLD = 0.0;

	// KANBAN_CARD.kanban_status 코드 -> 한글 라벨
	private static final String[] STATUS_LABELS = { "", "TODO(할 일)", "DOING(진행중)", "REVIEW(검토중)", "DONE(완료)" };

	private final VectorStore vectorStore;
	private final KanbanMapper kanbanMapper;
	private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd");

	public KanbanIndexingService(VectorStore vectorStore, KanbanMapper kanbanMapper) {
		this.vectorStore = vectorStore;
		this.kanbanMapper = kanbanMapper;
	}

	// 해당 팀의 활성 칸반 카드 전체를 색인 (담당자 이름 포함)
	// status=2(삭제)는 selectKanbanCardList 쿼리 자체에서 이미 제외됨
	public int indexTeamCards(long team_num) {
		// selectKanbanCardList가 Map 파라미터(team_num/tag/keyword/myOnly)를 받도록 바뀌어서,
		// 색인용으로는 team_num만 담아 팀의 활성 카드 전체를 조회한다 (필터 미지정 = 전체).
		Map<String, Object> param = new HashMap<>();
		param.put("team_num", team_num);
		List<KanbanCardVO> cards = kanbanMapper.selectKanbanCardList(param);

		List<Document> docs = cards.stream()
				.map(this::toCardDocument)
				.toList();

		if (!docs.isEmpty()) {
			vectorStore.add(docs);
		}
		log.info("[RAG] 칸반 색인 완료: team_num={}, {}건", team_num, docs.size());
		return docs.size();
	}

	// KanbanCardVO 하나를 프롬프트/색인용 Document로 변환(담당자 이름 포함).
	// 색인(indexTeamCards)과 "내 카드" 직접조회(searchMyCards)가 동일한 텍스트 형식을
	// 쓰도록 한 곳에 모아둔다 - 챗봇이 두 경로에서 온 카드를 같은 형태로 인용할 수 있게.
	private Document toCardDocument(KanbanCardVO card) {
		List<KanbanAssignVO> assignees = kanbanMapper.selectKanbanAssignList(card.getCard_num());
		String assigneeNames = assignees.stream()
				.map(KanbanAssignVO::getUser_name)
				.collect(Collectors.joining(", "));
		if (assigneeNames.isEmpty()) {
			assigneeNames = "미지정";
		}

		String statusLabel = (card.getKanban_status() >= 1 && card.getKanban_status() <= 4)
				? STATUS_LABELS[card.getKanban_status()]
				: "알수없음";

		String deadline = card.getDeadline() != null ? dateFormat.format(card.getDeadline()) : "미지정";

		String text = String.format(
				"[칸반 카드] %s\n상태: %s\n담당자: %s\n마감일: %s\n내용: %s",
				card.getTitle(),
				statusLabel,
				assigneeNames,
				deadline,
				card.getContent() != null ? card.getContent() : "(내용 없음)"
		);

		return new Document(
				"kanban-" + card.getCard_num(),
				text,
				Map.of(
						"team_num", card.getTeam_num(),
						"card_num", card.getCard_num(),
						"kanban_status", card.getKanban_status(),
						"source", "kanban"
				)
		);
	}

	// "내 칸반 카드 현황" 같은 담당자 기반 질문 처리용: 의미검색이 아니라 KANBAN_CARD를
	// "내가 쓴 카드 OR 내가 담당자로 지정된 카드"(myOnly 필터)로 직접 조회한다. 벡터스토어에
	// add하지 않고 프롬프트용 Document 목록만 만들어 돌려준다 - 검색이 아니라 "내 카드 전체"라
	// top-K 잘림이 없다. 담당자 필터가 정확한 정형 조건이라 의미검색보다 확실하다.
	public List<Document> searchMyCards(long team_num, long user_num) {
		Map<String, Object> param = new HashMap<>();
		param.put("team_num", team_num);
		param.put("myOnly", true);
		param.put("user_num", user_num);
		List<KanbanCardVO> cards = kanbanMapper.selectKanbanCardList(param);
		List<Document> docs = cards.stream()
				.map(this::toCardDocument)
				.toList();
		log.info("[RAG 칸반-내카드조회] team_num={}, user_num={}, {}건", team_num, user_num, docs.size());
		return docs;
	}

	// 카드 삭제(소프트 삭제, status=2) 시 벡터DB에서도 함께 제거.
	// indexTeamCards()는 "현재 활성 카드들을 추가"만 할 뿐, 더 이상 활성이 아닌 카드의
	// 예전 문서를 스스로 지우지는 않으므로 삭제 시점에 반드시 따로 호출해야 한다.
	public void deleteCard(long card_num) {
		vectorStore.delete(List.of("kanban-" + card_num));
		log.info("[RAG] 칸반 카드 삭제로 인한 색인 정리: card_num={}", card_num);
	}

	// 현재 질문과 관련 있는 해당 팀의 칸반 카드만 검색
	public List<Document> search(long team_num, String question) {
		List<Document> raw = vectorStore.similaritySearch(
				SearchRequest.builder()
						.query(question)
						.topK(TOP_K)
						.similarityThreshold(SIMILARITY_THRESHOLD)
						.filterExpression("team_num == " + team_num + " AND source == 'kanban'")
						.build()
		);

		// 안전망: Chroma의 filterExpression이 어떤 이유로든 다른 팀 데이터를
		// 걸러내지 못한 경우를 대비해, 자바 코드에서 team_num을 다시 한번 검증.
		// (metadata의 team_num이 Long/Integer 등 어떤 숫자 타입으로 들어와도
		// Number로 받아 longValue()로 비교하면 안전함)
		List<Document> result = raw.stream()
				.filter(d -> {
					Object tn = d.getMetadata().get("team_num");
					if (!(tn instanceof Number)) {
						log.warn("[RAG 칸반검색] team_num metadata 누락/타입이상 문서 제외: id={}", d.getId());
						return false;
					}
					boolean matches = ((Number) tn).longValue() == team_num;
					if (!matches) {
						log.warn("[RAG 칸반검색] 다른 팀 문서가 검색에 섞여 들어와 제외함: docTeam={}, 요청팀={}, id={}",
								tn, team_num, d.getId());
					}
					return matches;
				})
				// 안전망 2: 카드가 삭제(status=2)됐는데도 Chroma 벡터가 안 지워진 경우
				// (delete API를 안 거치고 DB를 직접 조작했거나, 색인 정리 훅이 누락된 경우)를
				// 대비해 실제 DB 기준으로 다시 한번 살아있는 카드인지 확인한다.
				// selectKanbanCard는 status=2인 카드에 대해 null을 반환하므로 그대로 활용.
				.filter(d -> {
					Object cn = d.getMetadata().get("card_num");
					if (!(cn instanceof Number)) {
						return true; // card_num이 없는 경우는 이 체크 대상이 아니므로 통과
					}
					long cardNum = ((Number) cn).longValue();
					// selectKanbanCard가 (card_num, team_num) 2-arg로 바뀌어, 위에서 검증한 team_num을 함께 넘김
					// (해당 팀의 status!=2 카드가 아니면 null 반환 → 삭제/타팀 카드 자동 제외)
					boolean stillActive = kanbanMapper.selectKanbanCard(cardNum, team_num) != null;
					if (!stillActive) {
						log.warn("[RAG 칸반검색] DB에서 이미 삭제/비활성화된 카드가 검색에 섞여 들어와 제외함 "
								+ "(색인 정리 누락 의심): card_num={}", cardNum);
						deleteCard(cardNum); // 자기 치유: 발견한 김에 벡터도 같이 정리
					}
					return stillActive;
				})
				.toList();

		log.info("[RAG 칸반검색] 결과={}건 (필터 전 원본={}건)", result.size(), raw.size());
		for (Document d : result) {
			log.info("[RAG 문서-칸반] {} | meta={}", d.getText(), d.getMetadata());
		}
		return result;
	}

	// 검색된 카드들을 프롬프트에 넣기 좋은 하나의 텍스트로 합침
	public static String toContextText(List<Document> documents) {
		return documents.stream()
				.map(Document::getText)
				.collect(Collectors.joining("\n---\n"));
	}

	// 특정 카드가 지금도 Chroma에 존재하는지 확인 (BOT_LOG.source_refs 대조용).
	// 실제 검색어는 필터가 이미 card_num으로 딱 하나만 골라내므로 의미가 없고,
	// filterExpression만으로 존재 여부를 가리는 용도.
	public boolean exists(long team_num, long card_num) {
		List<Document> found = vectorStore.similaritySearch(
				SearchRequest.builder()
						.query(String.valueOf(card_num))
						.topK(1)
						.similarityThreshold(0.0)
						.filterExpression("team_num == " + team_num + " AND source == 'kanban' AND card_num == " + card_num)
						.build()
		);
		return !found.isEmpty();
	}
}