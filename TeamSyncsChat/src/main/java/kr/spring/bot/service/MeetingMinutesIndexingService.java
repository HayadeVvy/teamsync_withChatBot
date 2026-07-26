package kr.spring.bot.service;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import kr.spring.minutes.dao.MeetingMinutesMapper;
import kr.spring.minutes.vo.MeetingMinutesAttendeeVO;
import kr.spring.minutes.vo.MeetingMinutesVO;
import lombok.extern.slf4j.Slf4j;

/**
 * 팀 회의록(MEETING_MINUTES)을 Chroma 벡터스토어에 색인/검색하는 서비스.
 * BOT_LOG, 채팅, 칸반, 일정과 같은 Chroma 컬렉션을 쓰지만 metadata의 "source"="minutes"로 구분.
 *
 * 회의록은 칸반 카드처럼 제목/작성자/참석자/내용/결정사항/액션아이템을 갖는 구조화된
 * 데이터라서, 회의록 1건 = Document 1건으로 통째로 색인한다.
 * (참석자 목록은 MeetingMinutesMapper.selectMeetingMinutesAttendeeList로 건마다 별도 조회 -
 *  KanbanIndexingService가 카드마다 담당자를 따로 조회하는 것과 같은 패턴)
 *
 * [주의] Chroma의 filterExpression(team_num == ...)만으로는 다른 팀 데이터가
 * 새어 들어오는 사고가 반복적으로 있었어서, similaritySearch 이후 자바 코드에서
 * team_num을 한 번 더 검증하는 안전망을 둔다.
 */
@Slf4j
@Service
public class MeetingMinutesIndexingService {

	// MeetingMinutesBotService에서 "결과 건수가 상한에 닿았는지" 판단할 때 같이 참조하므로
	// package-private으로 둠 (검색 결과가 TOP_K건이면 더 있을 수 있다는 신호로 씀).
	static final int TOP_K = 5;
	private static final double SIMILARITY_THRESHOLD = 0.0;

	private final VectorStore vectorStore;
	private final MeetingMinutesMapper meetingMinutesMapper;
	private final SimpleDateFormat dateTimeFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm");

	public MeetingMinutesIndexingService(VectorStore vectorStore, MeetingMinutesMapper meetingMinutesMapper) {
		this.vectorStore = vectorStore;
		this.meetingMinutesMapper = meetingMinutesMapper;
	}

	// 해당 팀의 활성 회의록 전체를 색인 (참석자 이름 포함)
	// status=2(삭제)는 selectMeetingMinutesListByTeam 쿼리 자체에서 이미 제외됨
	public int indexTeamMinutes(long team_num) {

	    List<MeetingMinutesVO> minutesList =
	            meetingMinutesMapper.selectMeetingMinutesListByTeam(team_num);

	    List<Document> docs = new ArrayList<>();

	    TokenTextSplitter splitter =
	    	    new TokenTextSplitter(
	    	        400,   // chunk size
	    	        100,   // overlap
	    	        10,
	    	        2000,
	    	        true, null
	    	    );

	    for (MeetingMinutesVO minutes : minutesList) {

	        List<MeetingMinutesAttendeeVO> attendees =
	                meetingMinutesMapper.selectMeetingMinutesAttendeeList(minutes.getMinutes_num());

	        String attendeeNames = attendees.stream()
	                .map(MeetingMinutesAttendeeVO::getUser_name)
	                .collect(Collectors.joining(", "));

	        if (attendeeNames.isEmpty()) {
	            attendeeNames = "미지정";
	        }

	        String meetingDate = minutes.getMeeting_date() != null
	                ? dateTimeFormat.format(minutes.getMeeting_date())
	                : "미지정";

	        String writerName =
	                (minutes.getWriter_name() != null && !minutes.getWriter_name().isBlank())
	                        ? minutes.getWriter_name()
	                        : "알수없음";

	        String scheduleTitle =
	                (minutes.getSchedule_title() != null && !minutes.getSchedule_title().isBlank())
	                        ? minutes.getSchedule_title()
	                        : "연결된 일정 없음";

	        String content =
	                (minutes.getContent() != null && !minutes.getContent().isBlank())
	                        ? minutes.getContent()
	                        : "(내용 없음)";

	        String decisionContent =
	                (minutes.getDecision_content() != null && !minutes.getDecision_content().isBlank())
	                        ? minutes.getDecision_content()
	                        : "(결정사항 없음)";

	        String actionItem =
	                (minutes.getAction_item() != null && !minutes.getAction_item().isBlank())
	                        ? minutes.getAction_item()
	                        : "(액션 아이템 없음)";

	        String text = String.format(
	                "[회의록] %s\n" +
	                "일시: %s\n" +
	                "작성자: %s\n" +
	                "참석자: %s\n" +
	                "연결 일정: %s\n\n" +
	                "내용:\n%s\n\n" +
	                "결정사항:\n%s\n\n" +
	                "액션 아이템:\n%s",
	                minutes.getTitle(),
	                meetingDate,
	                writerName,
	                attendeeNames,
	                scheduleTitle,
	                content,
	                decisionContent,
	                actionItem
	        );

	        Document original = new Document(
	                "minutes-" + minutes.getMinutes_num(),
	                text,
	                Map.of(
	                        "team_num", minutes.getTeam_num(),
	                        "minutes_num", minutes.getMinutes_num(),
	                        "source", "minutes"
	                )
	        );

	        // 긴 회의록을 여러 Chunk로 분리
	        List<Document> chunks = splitter.apply(List.of(original));

	        docs.addAll(chunks);
	    }

	    if (!docs.isEmpty()) {
	        vectorStore.add(docs);
	    }

	    log.info("[RAG] 회의록 색인 완료 : team_num={}, {} chunks", team_num, docs.size());

	    return docs.size();
	}

	// 회의록 1건 삭제 시 벡터DB에서도 함께 제거
	public void deleteMinutes(long minutes_num) {
		vectorStore.delete(List.of("minutes-" + minutes_num));
		log.info("[RAG] 회의록 삭제로 인한 색인 정리: minutes_num={}", minutes_num);
	}

	// 현재 질문과 관련 있는 해당 팀의 회의록만 검색
	public List<Document> search(long team_num, String question) {
		List<Document> raw = vectorStore.similaritySearch(
				SearchRequest.builder()
						.query(question)
						.topK(TOP_K)
						.similarityThreshold(SIMILARITY_THRESHOLD)
						.filterExpression("team_num == " + team_num + " AND source == 'minutes'")
						.build()
		);

		// 안전망: Chroma의 filterExpression이 어떤 이유로든 다른 팀 데이터를
		// 걸러내지 못한 경우를 대비해, 자바 코드에서 team_num을 다시 한번 검증.
		List<Document> result = raw.stream()
				.filter(d -> {
					Object tn = d.getMetadata().get("team_num");
					if (!(tn instanceof Number)) {
						log.warn("[RAG 회의록검색] team_num metadata 누락/타입이상 문서 제외: id={}", d.getId());
						return false;
					}
					boolean matches = ((Number) tn).longValue() == team_num;
					if (!matches) {
						log.warn("[RAG 회의록검색] 다른 팀 문서가 검색에 섞여 들어와 제외함: docTeam={}, 요청팀={}, id={}",
								tn, team_num, d.getId());
					}
					return matches;
				})
				// 안전망 2: 회의록이 삭제(status=2)됐는데도 Chroma 벡터가 안 지워진 경우
				// (delete API를 안 거치고 DB를 직접 조작했거나, 색인 정리 훅 누락)를 대비해
				// 실제 DB 기준으로 다시 한번 살아있는 회의록인지 확인한다.
				// selectMeetingMinutes는 status=2인 회의록에 대해 null을 반환하므로 그대로 활용.
				.filter(d -> {
					Object mn = d.getMetadata().get("minutes_num");
					if (!(mn instanceof Number)) {
						return true; // minutes_num이 없는 경우는 이 체크 대상이 아니므로 통과
					}
					long minutesNum = ((Number) mn).longValue();
					boolean stillActive = meetingMinutesMapper.selectMeetingMinutes(minutesNum) != null;
					if (!stillActive) {
						log.warn("[RAG 회의록검색] DB에서 이미 삭제/비활성화된 회의록이 검색에 섞여 들어와 제외함 "
								+ "(색인 정리 누락 의심): minutes_num={}", minutesNum);
						deleteMinutes(minutesNum); // 자기 치유: 발견한 김에 벡터도 같이 정리
					}
					return stillActive;
				})
				.toList();

		log.info("[RAG 회의록검색] 결과={}건 (필터 전 원본={}건)", result.size(), raw.size());
		for (Document d : result) {
			log.info("[RAG 문서-회의록] {} | meta={}", d.getText(), d.getMetadata());
		}
		return result;
	}

	// 검색된 회의록들을 프롬프트에 넣기 좋은 하나의 텍스트로 합침
	public static String toContextText(List<Document> documents) {
		return documents.stream()
				.map(Document::getText)
				.collect(Collectors.joining("\n---\n"));
	}

	// 특정 회의록이 지금도 Chroma에 존재하는지 확인 (BOT_LOG.source_refs 대조용).
	public boolean exists(long team_num, long minutes_num) {
		List<Document> found = vectorStore.similaritySearch(
				SearchRequest.builder()
						.query(String.valueOf(minutes_num))
						.topK(1)
						.similarityThreshold(0.0)
						.filterExpression("team_num == " + team_num + " AND source == 'minutes' AND minutes_num == " + minutes_num)
						.build()
		);
		return !found.isEmpty();
	}
}
