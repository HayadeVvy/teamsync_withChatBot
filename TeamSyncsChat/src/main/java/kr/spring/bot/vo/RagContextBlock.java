package kr.spring.bot.vo;

import java.util.List;

/**
 * 각 XxxBotService.buildContextBlock()의 결과.
 *
 * text  - 프롬프트에 그대로 붙일 블록 텍스트 (예: "[참고할 만한 자료 - 우리 팀 일정]\n...")
 * refIds - 이번 검색에서 실제로 근거로 쓰인 Chroma 문서들의 도메인 PK 목록
 *          (예: 칸반이면 card_num, 일정이면 schedule_num, 회의록이면 minutes_num,
 *          채팅이면 message_num). 검색 결과가 없었으면 빈 리스트.
 *
 * BotServiceImpl은 이 refIds를 BOT_LOG.source_refs에 "source:id" 형태로 같이 저장해두고,
 * 다음 턴에 [최근 대화]로 이 답변을 재사용하기 전에 그 id들이 지금도 Chroma에 있는지
 * 다시 확인(exists 체크)하는 데 쓴다. 원본 데이터/벡터스토어가 리셋되는 등으로
 * 더 이상 존재하지 않는 근거라면, 그 예전 답변은 재사용하지 않고 플레이스홀더로 치환한다.
 */
public record RagContextBlock(String text, List<Long> refIds) {
}
