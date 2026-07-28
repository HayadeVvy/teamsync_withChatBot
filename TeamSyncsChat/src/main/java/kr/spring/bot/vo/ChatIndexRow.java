package kr.spring.bot.vo;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString
public class ChatIndexRow {
	private long message_num;
	private long channel_num;
	private long team_num;
	private long user_num;
	private String userName;
	private String content;
	private String send_date;

	// 답글(parent_message)인 경우, 원본 메시지 내용/작성자. 답글이 아니면 둘 다 null.
	// 색인 텍스트에 원본 맥락을 같이 넣어야 "회의 어디서 해?" 같은 원본 질문에 대한
	// 답글("2층 F회의실이요")만으로는 못 찾던 검색이 잘 되게 함.
	private String parentContent;
	private String parentUserName;

	// 이 메시지에서 멘션된 팀원 이름들(", "로 연결). 멘션이 없으면 null.
	// 색인 텍스트/메타데이터에 넣어 "누가 멘션됐는지"를 챗봇이 검색·인용할 수 있게 함.
	private String mentionedNames;
}
