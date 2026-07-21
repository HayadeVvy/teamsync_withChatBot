package kr.spring.bot.vo;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

/**
 * 팀 컨텍스트 없이(비로그인 또는 팀 미선택) 챗봇에 질문할 때의 응답 DTO.
 * DB 저장 대상이 아니라서 BotLogVO 와 분리.
 *
 * actionLabel / actionUrl 이 둘 다 채워져 있으면 프론트에서 답변 아래에
 * 버튼(예: "로그인하러 가기", "팀 선택하러 가기")을 노출한다. 필요 없으면 둘 다 null.
 */
@Getter
@Setter
@AllArgsConstructor
public class BotAnswer {
	private String answer;
	private String actionLabel;
	private String actionUrl;

	public BotAnswer(String answer) {
		this(answer, null, null);
	}
}