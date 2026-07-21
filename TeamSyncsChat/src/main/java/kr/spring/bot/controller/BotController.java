package kr.spring.bot.controller;

import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpSession;
import kr.spring.bot.service.BotService;
import kr.spring.bot.service.ChatIndexingService;
import kr.spring.bot.service.KanbanIndexingService;
import kr.spring.bot.service.MeetingMinutesIndexingService;
import kr.spring.bot.service.ScheduleIndexingService;
import kr.spring.bot.vo.BotAnswer;
import kr.spring.bot.vo.BotLogVO;
import kr.spring.users.vo.PrincipalDetails;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping("/bot")
public class BotController {

	private final BotService botService;
	private final ChatIndexingService chatIndexingService;
	private final KanbanIndexingService kanbanIndexingService;
	private final ScheduleIndexingService scheduleIndexingService;
	private final MeetingMinutesIndexingService meetingMinutesIndexingService;

	public BotController(BotService botService,
			ChatIndexingService chatIndexingService,
			KanbanIndexingService kanbanIndexingService,
			ScheduleIndexingService scheduleIndexingService,
			MeetingMinutesIndexingService meetingMinutesIndexingService) {
		this.botService = botService;
		this.chatIndexingService = chatIndexingService;
		this.kanbanIndexingService = kanbanIndexingService;
		this.scheduleIndexingService = scheduleIndexingService;
		this.meetingMinutesIndexingService = meetingMinutesIndexingService;
	}

	// 챗봇에게 메시지 전송 (로그인 사용자). 팀을 아직 안 골랐으면 팀 데이터 질문만 유도, 그 외엔 일반 답변.
	@PostMapping(value = "/ask", produces = "application/json;charset=UTF-8")
	public BotAnswer ask(@AuthenticationPrincipal PrincipalDetails principal,
			HttpSession session,
			@RequestBody Map<String, String> body) {

		if (principal == null) {
			return new BotAnswer("로그인이 필요합니다.", "🔐 로그인하러 가기", "/member/login");
		}

		String message = body.get("message");
		if (message == null || message.trim().isEmpty()) {
			return new BotAnswer("메시지를 입력해 주세요.");
		}

		long userNum = principal.getUsersVO().getUser_num();
		Long teamNum = (Long) session.getAttribute("teamNum");

		if (teamNum == null) {
			// 팀을 아직 선택하지 않은 상태 (예: 팀 선택 홈 화면) - 팀 데이터 질문만 유도, 나머지는 일반 답변
			return botService.askTeamless(userNum, message.trim());
		}

		String answer = botService.ask(userNum, teamNum, message.trim());

		log.debug("<<챗봇 응답>> userNum={}, teamNum={}", userNum, teamNum);
		return new BotAnswer(answer);
	}

	// 비로그인 사용자용 챗봇 (랜딩/로그인 페이지). DB 저장 없음, 팀 데이터 질문은 로그인 유도.
	@PostMapping(value = "/guest-ask", produces = "application/json;charset=UTF-8")
	public BotAnswer guestAsk(@RequestBody Map<String, String> body) {
		String message = body.get("message");
		if (message == null || message.trim().isEmpty()) {
			return new BotAnswer("메시지를 입력해 주세요.");
		}
		return botService.askGuest(message.trim());
	}

	// 현재 팀 안에서의 대화 이력 조회 (챗봇 패널 열릴 때 이전 대화 복원용)
	@GetMapping("/history")
	public List<BotLogVO> history(@AuthenticationPrincipal PrincipalDetails principal, HttpSession session) {
		if (principal == null) {
			return List.of();
		}
		Long teamNum = (Long) session.getAttribute("teamNum");
		if (teamNum == null) {
			return List.of();
		}
		long userNum = principal.getUsersVO().getUser_num();
		return botService.getHistory(userNum, teamNum);
	}

	// [개발용] 로그인한 사용자가 속한 채널들의 최근 7일 채팅 메시지를 벡터DB에 색인.
	// 배포 전에 지우거나 관리자 전용으로 잠글 것.
	@PostMapping("/reindex-chat")
	public Map<String, Object> reindexChat(@AuthenticationPrincipal PrincipalDetails principal) {
		if (principal == null) {
			return Map.of("error", "로그인이 필요합니다.");
		}
		long userNum = principal.getUsersVO().getUser_num();
		return safelyReindex("채팅", () -> chatIndexingService.indexRecentMessagesForUser(userNum));
	}

	// [개발용] 현재 선택된 팀의 활성 칸반 카드 전체를 벡터DB에 색인.
	// 배포 전에 지우거나 관리자 전용으로 잠글 것.
	@PostMapping("/reindex-kanban")
	public Map<String, Object> reindexKanban(@AuthenticationPrincipal PrincipalDetails principal,
			HttpSession session) {
		if (principal == null) {
			return Map.of("error", "로그인이 필요합니다.");
		}
		Long teamNum = (Long) session.getAttribute("teamNum");
		if (teamNum == null) {
			return Map.of("error", "팀을 먼저 선택해 주세요.");
		}
		return safelyReindex("칸반", () -> kanbanIndexingService.indexTeamCards(teamNum));
	}

	// [개발용] 현재 선택된 팀의 활성 일정(캘린더) 전체를 벡터DB에 색인.
	// 배포 전에 지우거나 관리자 전용으로 잠글 것.
	@PostMapping("/reindex-schedule")
	public Map<String, Object> reindexSchedule(@AuthenticationPrincipal PrincipalDetails principal,
			HttpSession session) {
		if (principal == null) {
			return Map.of("error", "로그인이 필요합니다.");
		}
		Long teamNum = (Long) session.getAttribute("teamNum");
		if (teamNum == null) {
			return Map.of("error", "팀을 먼저 선택해 주세요.");
		}
		return safelyReindex("일정", () -> scheduleIndexingService.indexTeamSchedules(teamNum));
	}

	// [개발용] 현재 선택된 팀의 활성 회의록 전체를 벡터DB에 색인.
	// 배포 전에 지우거나 관리자 전용으로 잠글 것.
	@PostMapping("/reindex-minutes")
	public Map<String, Object> reindexMinutes(@AuthenticationPrincipal PrincipalDetails principal,
			HttpSession session) {
		if (principal == null) {
			return Map.of("error", "로그인이 필요합니다.");
		}
		Long teamNum = (Long) session.getAttribute("teamNum");
		if (teamNum == null) {
			return Map.of("error", "팀을 먼저 선택해 주세요.");
		}
		return safelyReindex("회의록", () -> meetingMinutesIndexingService.indexTeamMinutes(teamNum));
	}

	// 재색인 도중 Chroma 쪽 일시적 오류(예: "Error sending message to compactor" 같은
	// 컴팩션 내부 오류, 네트워크 문제 등)가 나면 그걸 그대로 500 스택트레이스로
	// 흘려보내지 않고, 프론트(F12 콘솔 등)에서 바로 읽을 수 있는 에러 메시지로 감싼다.
	private Map<String, Object> safelyReindex(String label, IntSupplier task) {
		try {
			int count = task.getAsInt();
			return Map.of("indexed", count);
		} catch (Exception e) {
			log.error("[개발용 재색인] {} 색인 실패", label, e);
			return Map.of("error", label + " 색인 중 오류가 발생했어요(Chroma 서버 쪽 일시적 오류일 수 있어요). "
					+ "잠시 후 다시 시도해 주세요.");
		}
	}
}