package kr.spring.bot.service;

/*
 * ============================================================
 * [RAG 기능 통째로 비활성화 - Chroma 없는 PC용]
 * ============================================================
 * 이 클래스는 BOT_LOG를 Chroma 벡터스토어에 색인/검색하는 RAG 기능이었는데,
 * Chroma를 로컬에 띄우지 않은 PC에서는 통째로 주석 처리해서 개발합니다.
 *
 * (주의) build.gradle 에서 spring-ai-starter-vector-store-chroma 의존성도
 * 같이 주석 처리해야 합니다. 그 의존성이 살아있으면 이 클래스를 안 써도
 * Spring Boot가 시작할 때 자동으로 Chroma에 접속을 시도해서 서버가 안 뜹니다.
 *
 * Chroma 세팅 끝난 뒤에는 아래 원본 코드 블록의 주석(/ * ... * /)만 풀면
 * 바로 원래대로 동작합니다.
 * ============================================================

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import kr.spring.bot.dao.BotMapper;
import kr.spring.bot.vo.BotLogVO;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class RagIndexingService {

	private static final int TOP_K = 3;
	private static final double SIMILARITY_THRESHOLD = 0.5;
	private static final int SENDER_USER = 1;
	private static final int SENDER_BOT = 2;

	private final VectorStore vectorStore;
	private final BotMapper botMapper;

	public RagIndexingService(VectorStore vectorStore, BotMapper botMapper) {
		this.vectorStore = vectorStore;
		this.botMapper = botMapper;
	}

	public void indexPair(long team_num, long bot_num, String question, String answer) {
		Document doc = new Document(
				"bot-" + bot_num,
				"질문: " + question + "\n답변: " + answer,
				Map.of("team_num", team_num, "bot_num", bot_num)
		);
		vectorStore.add(List.of(doc));
	}

	public List<Document> search(long team_num, String question) {
		return vectorStore.similaritySearch(
				SearchRequest.builder()
						.query(question)
						.topK(TOP_K)
						.similarityThreshold(SIMILARITY_THRESHOLD)
						.filterExpression("team_num == " + team_num)
						.build()
		);
	}

	public int reindexAll() {
		List<Long> teamNums = botMapper.selectDistinctTeamNums();
		int total = 0;
		for (Long teamNum : teamNums) {
			total += reindexTeam(teamNum);
		}
		log.info("[RAG] 백필 완료: 팀 {}개, 문서 {}건", teamNums.size(), total);
		return total;
	}

	private int reindexTeam(long team_num) {
		List<BotLogVO> logs = botMapper.selectAllByTeam(team_num);
		int count = 0;
		for (int i = 0; i < logs.size() - 1; i++) {
			BotLogVO cur = logs.get(i);
			BotLogVO next = logs.get(i + 1);
			if (cur.getSender() == SENDER_USER && next.getSender() == SENDER_BOT) {
				indexPair(team_num, next.getBot_num(), cur.getMessage(), next.getMessage());
				count++;
			}
		}
		return count;
	}

	public static String toContextText(List<Document> documents) {
		return documents.stream()
				.map(Document::getText)
				.collect(Collectors.joining("\n---\n"));
	}
}
*/ 