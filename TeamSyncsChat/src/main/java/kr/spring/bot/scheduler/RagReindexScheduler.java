package kr.spring.bot.scheduler;

import java.util.List;
import java.util.function.IntSupplier;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import kr.spring.bot.service.ChatIndexingService;
import kr.spring.bot.service.KanbanIndexingService;
import kr.spring.bot.service.MeetingMinutesIndexingService;
import kr.spring.bot.service.ScheduleIndexingService;
import kr.spring.team.service.TeamService;
import lombok.extern.slf4j.Slf4j;

/**
 * RAG 색인 안전망 배치.
 *
 * 채팅/칸반/일정/회의록은 각자 쓰기 시점(등록/수정/삭제)에 실시간으로 재색인되지만,
 * 배포 중 장애로 색인이 실패했거나, DB를 직접 조작한 경우처럼 실시간 훅이 놓치는
 * 경우를 대비해 이 배치가 주기적으로 전체 팀을 훑어 다시 색인해준다.
 *
 * 실시간 훅이 "즉시 반영"을 담당하고, 이 배치는 "최악의 경우에도 이 주기 안에는
 * 반드시 맞아떨어진다"는 최종 일관성(eventual consistency) 보장을 담당한다.
 *
 * [주의] 여러 인스턴스로 배포하면(오토스케일링 등) 이 스케줄러가 인스턴스마다 각각
 * 실행되어 임베딩 API 호출이 인스턴스 수만큼 중복된다. Document id가 고정이라
 * 중복 실행 자체가 데이터를 깨뜨리진 않지만, 비용 낭비를 막으려면 ShedLock 같은
 * 분산 락을 걸거나 별도의 단일 워커에서만 돌리는 걸 권장한다.   
 */
@Slf4j
@Component
@Profile("!test")
public class RagReindexScheduler {

	// 채팅 배치 재색인 시 조회할 기간(N일). 실시간 색인이 이미 대부분 커버하므로
	// 짧게 잡아도 충분 - 너무 길게 잡으면 스윕 한 번에 임베딩 호출이 많아짐.
	private static final int CHAT_REINDEX_DAYS = 3;

	private final TeamService teamService;
	private final ChatIndexingService chatIndexingService;
	private final KanbanIndexingService kanbanIndexingService;
	private final ScheduleIndexingService scheduleIndexingService;
	private final MeetingMinutesIndexingService meetingMinutesIndexingService;

	public RagReindexScheduler(TeamService teamService,
			ChatIndexingService chatIndexingService,
			KanbanIndexingService kanbanIndexingService,
			ScheduleIndexingService scheduleIndexingService,
			MeetingMinutesIndexingService meetingMinutesIndexingService) {
		this.teamService = teamService;
		this.chatIndexingService = chatIndexingService;
		this.kanbanIndexingService = kanbanIndexingService;
		this.scheduleIndexingService = scheduleIndexingService;
		this.meetingMinutesIndexingService = meetingMinutesIndexingService;
	}

	// 기본 1시간마다 실행. application.yml의 teamsync.rag.reindex-interval-ms로 조정 가능.
	@Scheduled(fixedRateString = "${teamsync.rag.reindex-interval-ms:3600000}",
			initialDelayString = "${teamsync.rag.reindex-initial-delay-ms:60000}")
	public void reindexAllActiveTeams() {
		List<Long> teamNums = teamService.selectAllActiveTeamNums();
		log.info("[RAG 배치] 안전망 재색인 시작 - 대상 팀 {}개", teamNums.size());

		for (Long teamNum : teamNums) {
			reindexTeamQuietly(teamNum);
		}

		log.info("[RAG 배치] 안전망 재색인 종료 - 대상 팀 {}개", teamNums.size());
	}

	private void reindexTeamQuietly(long teamNum) {
		safely("채팅", teamNum, () -> chatIndexingService.indexRecentMessagesForTeam(teamNum, CHAT_REINDEX_DAYS));
		safely("칸반", teamNum, () -> kanbanIndexingService.indexTeamCards(teamNum));
		safely("일정", teamNum, () -> scheduleIndexingService.indexTeamSchedules(teamNum));
		safely("회의록", teamNum, () -> meetingMinutesIndexingService.indexTeamMinutes(teamNum));
	}

	// 배치 스윕 도중 한 팀의 한 소스에서 색인이 실패해도, 나머지 팀/소스는 계속 진행되도록
	// 예외를 여기서 삼키고 경고 로그만 남긴다.
	private void safely(String label, long teamNum, IntSupplier task) {
		try {
			int count = task.getAsInt();
			log.debug("[RAG 배치] {} 재색인 완료 - team_num={}, {}건", label, teamNum, count);
		} catch (Exception e) {
			log.warn("[RAG 배치] {} 재색인 실패 - team_num={}", label, teamNum, e);
		}
	}
}
