package kr.spring.bot.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import kr.spring.bot.vo.ChatIndexRow;
import kr.spring.chat.dao.ChatMapper;
import lombok.extern.slf4j.Slf4j;

/**
 * 팀 채팅 메시지를 Chroma 벡터스토어에 색인/검색하는 서비스.
 * 다른 소스(칸반 등)와 같은 Chroma 컬렉션을 쓰지만,
 * 문서 메타데이터의 "source"="chat" 으로 구분해서 서로 안 섞이게 함.
 *
 * BOT_LOG 검색이랑 성격이 달라서(짧고 잡담성 메시지가 많음) TopK/Threshold를 따로 둠.
 *
 * [주의] Chroma의 filterExpression(team_num == ...)만으로는 다른 팀/채널 데이터가
 * 새어 들어오는 사고가 있었어서, similaritySearch 이후 자바 코드에서 team_num을
 * 한 번 더 검증하는 안전망을 둔다.
 */
@Slf4j
@Service
public class ChatIndexingService {
	// ChatBotService에서 "결과 건수가 상한에 닿았는지" 판단할 때 같이 참조하므로
	// package-private으로 둠 (검색 결과가 TOP_K건이면 더 있을 수 있다는 신호로 씀).
	static final int TOP_K = 5;
	// 임계값이 너무 낮으면(0에 가까우면) 질문과 관련 없는 채팅도 team_num만 맞으면
	// top-5 안에 들 때마다 프롬프트에 끼어들어 답변이 산만해짐(예: 회의록 질문에 무관한
	// 잡담 인용). 반대로 너무 높으면 짧은 한국어 채팅이 다 걸러짐.
	// 칸반/일정/회의록 검색에서 실제 관련 문서가 distance 0.6~0.72 범위에 잡히는 걸 감안해
	// 채팅도 0.3으로 둠 - 관련 있는 메시지는 통과시키고 완전 무관한 잡담만 거른다.
	private static final double SIMILARITY_THRESHOLD = 0.3;

	//색인 대상 기간(N일)
	private static final int DEFAULT_INDEX_DAYS = 7;

	// 실시간 단건 색인 시 사용하는 시각 포맷 (벌크 색인의 send_date 표시와 맞춤)
	private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private final VectorStore vectorStore;
	private final ChatMapper chatMapper;

	//위의 것들 생성자 제작
	public ChatIndexingService(VectorStore vectoreStore, ChatMapper chatMapper)
	{
		this.chatMapper = chatMapper;
		this.vectorStore = vectoreStore;
	}

	// 답글(parent_message)인 메시지는 원본 없이 답글 내용만 색인하면 의미가 불완전해서
	// ("2층 F회의실이요"만 봐서는 무엇에 대한 답인지 임베딩이 못 잡아냄) 검색이 잘 안 됨.
	// 원본 작성자/내용을 같이 텍스트에 넣어 "회의 어디서 해?" 같은 원본 질문 키워드로도
	// 답글이 검색되게 한다. 답글이 아니면(parentContent == null) 기존 포맷 그대로.
	private static String buildIndexText(String timestamp, String userName, String content,
			String parentUserName, String parentContent, String mentionedNames) {
		String base;
		if (parentContent == null || parentContent.isBlank()) {
			base = "[" + timestamp + "] " + userName + ": " + content;
		} else {
			String who = (parentUserName == null || parentUserName.isBlank()) ? "이전 메시지" : parentUserName + "님";
			base = "[" + timestamp + "] " + userName + " (" + who + "의 \"" + parentContent + "\"에 대한 답글): " + content;
		}
		// 멘션이 있으면 "누가 멘션됐는지"를 텍스트에 명시해, "@이름"만으로는 약하게 잡히던
		// 임베딩을 보강한다. ("이서연 멘션된 메시지" 같은 질문으로도 검색되게 함)
		if (mentionedNames != null && !mentionedNames.isBlank()) {
			base = base + " (멘션: " + mentionedNames + ")";
		}
		return base;
	}

	// 색인 문서 메타데이터 생성. 멘션이 있을 때만 "mentioned" 키를 추가(값이 null이면 넣지 않음).
	private static Map<String, Object> buildMetadata(long team_num, long channel_num, long message_num,
			String mentionedNames) {
		Map<String, Object> meta = new java.util.HashMap<>();
		meta.put("team_num", team_num);
		meta.put("channel_num", channel_num);
		meta.put("message_num", message_num);
		meta.put("source", "chat");
		if (mentionedNames != null && !mentionedNames.isBlank()) {
			meta.put("mentioned", mentionedNames);
		}
		return meta;
	}

	//유저들이 보낸 메시지 인덱싱
	public int indexRecentMessagesForUser(long user_num, int days)
	{
		//현재 날짜를 구해서, 그날에서 days를 뺀만큼 회기
		LocalDateTime since = LocalDateTime.now().minusDays(days);
		//오늘 날짜로 부터 since까지의 채팅을 List로 받아오기
		List<ChatIndexRow> rows = chatMapper.selectRecentMessagesForUser(user_num, since);

		//위에서 가져온 리스트에서 채팅이 비어있는 row는 빼고 아래와 같이 정리
		//id= 태그, text= AI가 실제로 읽을 내용, metadata, 문서에 대한 정보
		//원문 인용/시각 표시가 가능하도록 텍스트 맨 앞에 전송 시각을 [ ]로 붙임
		List<Document> docs = rows.stream()
				.filter(row -> row.getContent() != null && !row.getContent().isBlank())
				.map(row -> new Document(
						"chat-" + row.getMessage_num(),
						buildIndexText(row.getSend_date(), row.getUserName(), row.getContent(),
								row.getParentUserName(), row.getParentContent(), row.getMentionedNames()),
						buildMetadata(row.getTeam_num(), row.getChannel_num(), row.getMessage_num(),
								row.getMentionedNames())
				))
				.toList();

		if(!docs.isEmpty())
		{
			vectorStore.add(docs);
		}
		log.info("[RAG] 채팅 색인 완료: user_num={}, 최근{}일, {}건", user_num, days, docs.size());
		return docs.size();
	}

	// 팀 전체 채널의 최근 메시지를 색인 (배치 재색인 스윕용 - 특정 사용자로 안 좁힘).
	// 로직은 indexRecentMessagesForUser와 동일, 조회 범위만 사용자 단위 대신 팀 단위.
	public int indexRecentMessagesForTeam(long team_num, int days) {
		LocalDateTime since = LocalDateTime.now().minusDays(days);
		List<ChatIndexRow> rows = chatMapper.selectRecentMessagesForTeam(team_num, since);

		List<Document> docs = rows.stream()
				.filter(row -> row.getContent() != null && !row.getContent().isBlank())
				.map(row -> new Document(
						"chat-" + row.getMessage_num(),
						buildIndexText(row.getSend_date(), row.getUserName(), row.getContent(),
								row.getParentUserName(), row.getParentContent(), row.getMentionedNames()),
						buildMetadata(row.getTeam_num(), row.getChannel_num(), row.getMessage_num(),
								row.getMentionedNames())
				))
				.toList();

		if (!docs.isEmpty()) {
			vectorStore.add(docs);
		}
		log.info("[RAG] 채팅 팀 단위 색인 완료: team_num={}, 최근{}일, {}건", team_num, days, docs.size());
		return docs.size();
	}

	public int indexRecentMessagesForTeam(long team_num) {
		return indexRecentMessagesForTeam(team_num, DEFAULT_INDEX_DAYS);
	}

	public int indexRecentMessagesForUser(long user_num)
	{
		return indexRecentMessagesForUser(user_num, DEFAULT_INDEX_DAYS);
	}

	// 채팅 메시지 1건을 전송 즉시 벡터DB에 색인 (실시간 색인).
	// 메시지 하나를 보낼 때마다 팀 전체를 재색인하는 건 낭비가 커서(칸반 카드와 달리
	// 채팅은 빈도가 훨씬 높음), 이 메시지 하나만 Document로 만들어 추가하는 방식으로 처리.
	// 텍스트 맨 앞에 전송 시각을 붙여서, 벌크 색인(indexRecentMessagesForUser)과
	// 동일한 형식을 유지 - 챗봇이 원문/시각을 그대로 인용할 수 있게 함.
	public void indexSingleMessage(long team_num, long channel_num, long message_num, String userName, String content) {
		indexSingleMessage(team_num, channel_num, message_num, userName, content, null, null, null);
	}

	// 답글로 보낸 메시지는 원본 작성자/내용(parentUserName/parentContent)을 같이 넘겨주면
	// buildIndexText()가 "OO님의 "..."에 대한 답글" 형태로 맥락을 붙여 색인한다.
	// 답글이 아니면 parentUserName/parentContent를 null로 넘기면 기존과 동일하게 동작.
	public void indexSingleMessage(long team_num, long channel_num, long message_num, String userName, String content,
			String parentUserName, String parentContent) {
		indexSingleMessage(team_num, channel_num, message_num, userName, content, parentUserName, parentContent, null);
	}

	// 멘션이 포함된 메시지는 멘션된 팀원 이름들(", "로 연결)을 mentionedNames로 넘겨주면
	// 색인 텍스트에 "(멘션: 이름...)"을 붙이고 메타데이터에도 남겨, 챗봇이 멘션을 검색·인용할 수 있게 한다.
	// 멘션이 없으면 mentionedNames를 null로 넘기면 기존과 동일하게 동작.
	public void indexSingleMessage(long team_num, long channel_num, long message_num, String userName, String content,
			String parentUserName, String parentContent, String mentionedNames) {
		if (content == null || content.isBlank()) {
			return; // 파일만 있고 텍스트가 없는 메시지 등은 색인 대상에서 제외
		}
		String timestamp = LocalDateTime.now().format(TIMESTAMP_FORMAT);
		Document doc = new Document(
				"chat-" + message_num,
				buildIndexText(timestamp, userName, content, parentUserName, parentContent, mentionedNames),
				buildMetadata(team_num, channel_num, message_num, mentionedNames)
		);
		vectorStore.add(List.of(doc));
		log.info("[RAG] 채팅 실시간 색인: team_num={}, channel_num={}, message_num={}, 멘션={}",
				team_num, channel_num, message_num, mentionedNames);
	}

	// 채널(채팅방) 삭제 시, 그 채널의 메시지들을 벡터DB에서도 함께 제거.
	// DB에서 메시지가 하드 삭제되기 전에 message_num 목록을 미리 받아서 호출해야 함
	// (색인 시 id를 "chat-{message_num}"으로 고정해뒀기 때문에 정확히 지울 수 있음).
	public void deleteChannelMessages(long channel_num, List<Long> messageNums) {
		if (messageNums == null || messageNums.isEmpty()) {
			return;
		}
		List<String> ids = messageNums.stream().map(n -> "chat-" + n).toList();
		vectorStore.delete(ids);
		log.info("[RAG] 채널 삭제로 인한 색인 정리: channel_num={}, {}건 제거", channel_num, ids.size());
	}

	// 챗봇 "내 멘션" 답변용 조회 기간(N일). 멘션은 드물어서 채팅 색인(7일)보다 넉넉히 잡음.
	private static final int MY_MENTIONS_DAYS = 30;

	// 챗봇 "내가 멘션된 메시지" 전용 조회. 의미검색이 아니라 CHAT_MENTION을 로그인 사용자
	// 기준으로 직접 조회하므로, 이름을 문장에서 파싱할 필요 없이 정확히 "본인이 멘션된" 것만 나온다.
	// searchMyCards(칸반 내 카드)와 같은 방식 - 색인 텍스트/메타데이터 포맷도 채팅 색인과 동일하게 맞춤.
	public List<Document> searchMyMentions(long team_num, long user_num) {
		LocalDateTime since = LocalDateTime.now().minusDays(MY_MENTIONS_DAYS);
		List<ChatIndexRow> rows = chatMapper.selectRecentMentionsForUser(team_num, user_num, since);
		List<Document> docs = rows.stream()
				.filter(row -> row.getContent() != null && !row.getContent().isBlank())
				.map(row -> new Document(
						"chat-" + row.getMessage_num(),
						buildIndexText(row.getSend_date(), row.getUserName(), row.getContent(),
								row.getParentUserName(), row.getParentContent(), row.getMentionedNames()),
						buildMetadata(row.getTeam_num(), row.getChannel_num(), row.getMessage_num(),
								row.getMentionedNames())
				))
				.toList();
		log.info("[RAG 채팅-내멘션조회] team_num={}, user_num={}, {}건", team_num, user_num, docs.size());
		return docs;
	}

	//현재 질문과 관련있는 해당 팀의 채팅 메세지만 검색(다른팀 채팅은 절대 안 섞이도록 team_num으로 필터링
	public List<Document> search(long team_num, String question) {
		List<Document> raw = vectorStore.similaritySearch(SearchRequest.builder()
				.query(question)
				.topK(TOP_K)
				.similarityThreshold(SIMILARITY_THRESHOLD)
				.filterExpression("team_num == " + team_num + " AND source == 'chat'")
				.build()
		);

		// 안전망: Chroma의 filterExpression이 어떤 이유로든 다른 팀 데이터를
		// 걸러내지 못한 경우를 대비해, 자바 코드에서 team_num을 다시 한번 검증.
		List<Document> result = raw.stream()
				.filter(d -> {
					Object tn = d.getMetadata().get("team_num");
					if (!(tn instanceof Number)) {
						log.warn("[RAG 채팅검색] team_num metadata 누락/타입이상 문서 제외: id={}", d.getId());
						return false;
					}
					boolean matches = ((Number) tn).longValue() == team_num;
					if (!matches) {
						log.warn("[RAG 채팅검색] 다른 팀 문서가 검색에 섞여 들어와 제외함: docTeam={}, 요청팀={}, id={}",
								tn, team_num, d.getId());
					}
					return matches;
				})
				.toList();

		log.info("[RAG 채팅검색] 결과={}건 (필터 전 원본={}건)", result.size(), raw.size());
		for (Document d : result) {
			log.info("[RAG 문서] {} | meta={}", d.getText(), d.getMetadata());
		}
		return result;
	}

	//검색된 채팅 메세지들을 프롬프트에 넣기 좋은 하나의 텍스트로 합침
	//각 document객체에서 text를 가져와서 줄바꿈을 포함에 하나의 택스트로 합침
	//EX: A,B,C -> A+B -> (A+B)+C -> A+B+C가 됨
	public static String toContextText(List<Document> documents)
	{
		return documents.stream().map(Document::getText).reduce((a,b) -> a + "\n" + b).orElse("");

	}

	// 특정 채팅 메시지가 지금도 Chroma에 존재하는지 확인 (BOT_LOG.source_refs 대조용).
	public boolean exists(long team_num, long message_num) {
		List<Document> found = vectorStore.similaritySearch(SearchRequest.builder()
				.query(String.valueOf(message_num))
				.topK(1)
				.similarityThreshold(0.0)
				.filterExpression("team_num == " + team_num + " AND source == 'chat' AND message_num == " + message_num)
				.build()
		);
		return !found.isEmpty();
	}

}