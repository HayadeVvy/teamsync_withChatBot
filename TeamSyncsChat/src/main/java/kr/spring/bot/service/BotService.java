package kr.spring.bot.service;

import java.util.List;

import kr.spring.bot.vo.BotAnswer;
import kr.spring.bot.vo.BotLogVO;

//삭제 할 주석입니다.
public interface BotService {
	String ask(long user_num, long team_num, String message);
	List<BotLogVO> getHistory(long user_num, long team_num);
	BotAnswer askGuest(String message);
	BotAnswer askTeamless(long user_num, String message);
}