package kr.spring.bot.vo;

import java.sql.Date;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString
public class BotLogVO {
	private long bot_num;
	private long user_num;
	private long team_num;
	private String message;
	private int sender;
	// 챗봇 답변(sender=2)이 근거로 쓴 Chroma 문서 참조. "source:id,source:id" 형식
	// (예: chat:12,kanban:45). BOT_LOG-Chroma 대조용 - RagContextBlock 참고.
	private String source_refs;
	private Date reg_date;
}
