package kr.spring.chat.controller;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import kr.spring.bot.service.ChatIndexingService;
import kr.spring.chat.service.ChatService;
import kr.spring.chat.vo.ChatChannelVO;
import kr.spring.chat.vo.ChatFileVO;
import kr.spring.chat.vo.ChatMentionVO;
import kr.spring.chat.vo.ChatMessageVO;
import kr.spring.chat.vo.ChatReadStatusVO;
import kr.spring.notification.service.NotificationService;
import kr.spring.notification.vo.NotificationVO;
import kr.spring.storage.service.StorageService;
import kr.spring.storage.vo.FileFolderVO;
import kr.spring.team.vo.TeamMemberVO;
import kr.spring.users.vo.PrincipalDetails;
import kr.spring.util.FileUtil;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping("/chat")
public class ChatRestController {

	private final ChatService chatService;
	private final SimpMessagingTemplate messagingTmeplate;
	private final StorageService storageService;
	private final ChatIndexingService chatIndexingService;
	private final NotificationService notificationService;

	// 알림 content 컬럼이 VARCHAR2(1000)(바이트 기준)이라 멘션된 메시지 내용이 길면
	// 한글 기준으로 쉽게 넘칠 수 있음. 안전하게 미리보기만 잘라서 넣는다.
	private static final int NOTI_CONTENT_PREVIEW_LEN = 50;

	public ChatRestController(ChatService chatService,SimpMessagingTemplate messagingTmeplate,StorageService storageService,ChatIndexingService chatIndexingService,NotificationService notificationService) {
		this.chatService = chatService;
		this.messagingTmeplate = messagingTmeplate;
		this.storageService = storageService;
		this.chatIndexingService = chatIndexingService;
		this.notificationService = notificationService;

	}

	private String previewContent(String content) {
		if (content == null) {
			return "";
		}
		return content.length() > NOTI_CONTENT_PREVIEW_LEN
				? content.substring(0, NOTI_CONTENT_PREVIEW_LEN) + "..."
				: content;
	}

	@GetMapping("/messages/{channel_num}")
	public ResponseEntity<List<ChatMessageVO>> getMessage(@PathVariable("channel_num") long channel_num){
		List<ChatMessageVO> list = chatService.selectMessageList(channel_num);

		return ResponseEntity.ok(list);
	}

	@PostMapping("/channel")
	public ResponseEntity<ChatChannelVO> createChannelAsync(ChatChannelVO channelVO,@AuthenticationPrincipal PrincipalDetails principal,HttpSession session){
		long user_num = principal.getUsersVO().getUser_num();
		channelVO.setCreate_by(user_num);

		long team_num = (Long)session.getAttribute("teamNum");
		channelVO.setTeam_num(team_num);

		chatService.insertChannel(channelVO);

		//채널 생성 시 폴더 자동 생성
		FileFolderVO folderVO = new FileFolderVO();
		folderVO.setTeam_num(team_num);
		folderVO.setFolder_name(channelVO.getChannel_name());
		folderVO.setParent_folder_num(null);
		folderVO.setIs_chat_folder("Y");
		folderVO.setChannel_num(channelVO.getChannel_num());
		storageService.insertFolder(folderVO);

		return ResponseEntity.ok(channelVO);
	}

	@PostMapping("/send")
	public ResponseEntity<?> sendMessage(@RequestParam(value="content",required=false) String content,
										 @RequestParam(value="file",required=false) MultipartFile file,
										 @RequestParam("channel_num") long channel_num,
										 @AuthenticationPrincipal PrincipalDetails principal,
										 @RequestParam(value="parent_message", required=false) Long parent_message,
										 HttpSession session,
										 HttpServletRequest request) throws IOException{
		long user_num = principal.getUsersVO().getUser_num();
		String userName = principal.getUsersVO().getUser_name();
		long team_num = (Long)session.getAttribute("teamNum");
		//메시지VO 셋팅
		ChatMessageVO msgVO = new ChatMessageVO();
		msgVO.setChannel_num(channel_num);
		msgVO.setUser_num(user_num);
		msgVO.setContent(content);
		msgVO.setUserName(userName);

		//파일VO 세팅
		ChatFileVO fileVO = null;
		if(file != null && !file.isEmpty()) {
			String saveName = FileUtil.createFile(request, file);

			Long folderNum = storageService.selectFolderNumByChannelNum(channel_num);

			fileVO = new ChatFileVO();
			fileVO.setTeam_num(team_num);
			fileVO.setChannel_num(msgVO.getChannel_num());
			fileVO.setUploader_num(user_num);
			fileVO.setOrigin_name(file.getOriginalFilename());
			fileVO.setSave_name(saveName);
			fileVO.setFile_path("/assets/upload/"+saveName);
			fileVO.setFile_size(file.getSize());
			fileVO.setFile_source("CHAT");

			if(folderNum != null) {
				fileVO.setFolder_num(folderNum);
			}

			String mimeType = file.getContentType();
			fileVO.setFile_type(mimeType != null && mimeType.startsWith("image/") ? "IMAGE" : "FILE");

			msgVO.setOrigin_name(file.getOriginalFilename());
		    msgVO.setFile_size(file.getSize());
		    msgVO.setFile_type(fileVO.getFile_type());
		}

		ChatMessageVO parentMsg = null;
		if (parent_message != null && parent_message > 0) {
		    parentMsg = chatService.selectMessageByNum(parent_message);
		    msgVO.setParent_message(parent_message);
		    if (parentMsg != null) {
		        msgVO.setParentContent(parentMsg.getContent());
		        msgVO.setParentUserName(parentMsg.getUserName());
		    }
		}

		chatService.sendMessage(msgVO, fileVO);
		if (fileVO != null) {
		    msgVO.setFile_num(fileVO.getFile_num());
		}

		// 답글 알림 (noti_type 2 = 채팅). 원본 작성자가 본인이거나(자기 답글) 원본 메시지를
		// 못 찾은 경우는 제외. 알림 발송 실패가 메시지 전송 자체를 실패시키지 않도록 예외를 삼킴.
		if (parentMsg != null && parentMsg.getUser_num() != user_num) {
			try {
				NotificationVO noti = new NotificationVO();
				noti.setSender_num(user_num);
				noti.setReceiver_num(parentMsg.getUser_num());
				noti.setTeam_num(team_num);
				noti.setNoti_type(2);
				noti.setTitle("새 답글");
				noti.setContent(userName + "님이 답글을 남겼습니다: " + previewContent(content));
				noti.setLink("/chat/list");
				notificationService.addNotification(noti);
			} catch (Exception e) {
				log.warn("채팅 답글 알림 발송 실패 - channel_num={}, message_num={}",
						channel_num, msgVO.getMessage_num(), e);
			}
		}

		// 이 메시지에서 멘션된 팀원 이름을 모아 색인 텍스트/메타데이터에 넣는다(챗봇이 멘션 검색 가능하도록).
		List<String> mentionedNames = new ArrayList<>();
		if(content != null && content.contains("@")) {
			List<TeamMemberVO> members = chatService.selectTeamMembers(team_num);
			for(TeamMemberVO member : members) {
				if(content.contains("@" + member.getUser_name())) {
					ChatMentionVO mentionVO = new ChatMentionVO();
					mentionVO.setMessage_num(msgVO.getMessage_num());
					mentionVO.setMentioned_member_num(member.getUser_num());
					chatService.insertMention(mentionVO);
					mentionedNames.add(member.getUser_name());

					// 멘션 알림 (noti_type 2 = 채팅). 자기 자신을 멘션한 경우는 제외.
					// 알림 발송 실패가 메시지 전송 자체를 실패시키지 않도록 예외를 삼킴.
					if (member.getUser_num() != user_num) {
						try {
							NotificationVO noti = new NotificationVO();
							noti.setSender_num(user_num);
							noti.setReceiver_num(member.getUser_num());
							noti.setTeam_num(team_num);
							noti.setNoti_type(2);
							noti.setTitle("새 멘션");
							noti.setContent(userName + "님이 회원님을 멘션했습니다: " + previewContent(content));
							noti.setLink("/chat/list");
							notificationService.addNotification(noti);
						} catch (Exception e) {
							log.warn("채팅 멘션 알림 발송 실패 - channel_num={}, message_num={}",
									channel_num, msgVO.getMessage_num(), e);
						}
					}
				}
			}
		}

		messagingTmeplate.convertAndSend("/sub/chat/room/"+msgVO.getChannel_num(),msgVO);

		// 전송 직후 벡터DB에도 바로 반영해서, 다음 챗봇 질문부터 검색 대상에 포함되게 함.
		// 색인 실패가 채팅 전송 자체를 실패시키지 않도록 예외를 삼키고 경고 로그만 남김.
		try {
			String parentUserNameForIndex = parentMsg != null ? parentMsg.getUserName() : null;
			String parentContentForIndex = parentMsg != null ? parentMsg.getContent() : null;
			String mentionedNamesForIndex = mentionedNames.isEmpty() ? null : String.join(", ", mentionedNames);
			chatIndexingService.indexSingleMessage(team_num, msgVO.getChannel_num(), msgVO.getMessage_num(), userName, content,
					parentUserNameForIndex, parentContentForIndex, mentionedNamesForIndex);
		} catch (Exception e) {
			log.warn("채팅 메시지 실시간 색인 실패 - channel_num={}, message_num={}", msgVO.getChannel_num(), msgVO.getMessage_num(), e);
		}

		return ResponseEntity.ok().build();
	}

	//채팅방 삭제
	@DeleteMapping("/channel/{channel_num}")
	public ResponseEntity<?> deleteChannel(@PathVariable("channel_num") long channel_num,
										   @AuthenticationPrincipal PrincipalDetails principal,
										   HttpSession session){
		int teamRole = 1;
		if(teamRole != 1 && teamRole != 2) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body("권한이 없습니다.");
		}

		//기본 채널 삭제 방지
		//is_default 확인 로직 변경
		ChatChannelVO channel = chatService.selectChannelByNum(channel_num);
		if(channel == null) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body("채널을 찾을 수 없습니다.");
		}

		if("Y".equals(channel.getIs_default())) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("기본 채널은 삭제할 수 없습니다.");
		}

		// DB에서 메시지가 하드 삭제되기 전에 message_num 목록을 미리 확보
		// (색인 정리 시 "chat-{message_num}" id로 정확히 지우기 위함)
		List<Long> messageNums = chatService.selectMessageList(channel_num).stream()
				.map(ChatMessageVO::getMessage_num)
				.toList();

		chatService.deleteChannel(channel_num);

		// 삭제된 채널의 메시지들을 벡터DB에서도 함께 제거 (유령 메시지 방지)
		try {
			chatIndexingService.deleteChannelMessages(channel_num, messageNums);
		} catch (Exception e) {
			log.warn("채널 삭제 후 색인 정리 실패 - channel_num={}", channel_num, e);
		}

		return ResponseEntity.ok().build();
	}

	@PostMapping("/read/{channel_num}")
	public ResponseEntity<?> updateReadStatus(@PathVariable("channel_num") long channel_num,@AuthenticationPrincipal PrincipalDetails principal){
		long user_num = principal.getUsersVO().getUser_num();

		//최신 메시지 번호 조회
		long lastMessageNum = chatService.selectLastMessageNum(channel_num);

		ChatReadStatusVO readStatusVO = new ChatReadStatusVO();
		readStatusVO.setChannel_num(channel_num);
		readStatusVO.setUser_num(user_num);
		readStatusVO.setLast_read_message_num(lastMessageNum);

		ChatReadStatusVO existing = chatService.selectReadStatus(readStatusVO);
		if(existing == null) {
			chatService.insertReadStatus(readStatusVO);
		}else {
			chatService.updateReadStatus(readStatusVO);
		}

		return ResponseEntity.ok().build();
	}

	@GetMapping("/members/{team_num}")
	public ResponseEntity<List<TeamMemberVO>> getTeamMembers(@PathVariable("team_num") long tema_num){
		List<TeamMemberVO> members = chatService.selectTeamMembers(tema_num);
		return ResponseEntity.ok(members);
	}


}
