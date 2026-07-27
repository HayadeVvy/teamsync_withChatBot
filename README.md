# TeamSync — 소규모 팀을 위한 통합 협업 관리 웹 서비스

![cover](./assets/cover.png)

<p align="center">
  <img src="https://img.shields.io/badge/Java-007396?logo=openjdk&logoColor=white">
  <img src="https://img.shields.io/badge/Spring%20Boot-6DB33F?logo=springboot&logoColor=white">
  <img src="https://img.shields.io/badge/Spring%20Security-6DB33F?logo=springsecurity&logoColor=white">
  <img src="https://img.shields.io/badge/Oracle-F80000?logo=oracle&logoColor=white">
  <img src="https://img.shields.io/badge/WebSocket%20STOMP-010101">
  <img src="https://img.shields.io/badge/RAG%20Chatbot-4285F4">
</p>

## Contents

- [Introduction](#introduction)
- [Overview](#overview)
- [Tech Stack](#tech-stack)
- [Team & Roles](#team--roles)
- [Features](#features)
- [Design Documents](#design-documents)
- [Database](#database)
- [Screenshots](#screenshots)
- [Usage](#usage)
- [Project Structure](#project-structure)
- [References](#references)

## Introduction

> 소규모 팀의 협업은 일정, 업무, 문서, 대화가 서로 다른 도구에 흩어지면서
> 정보를 찾는 데 드는 비용이 빠르게 커집니다.
> 캘린더는 캘린더대로, 업무는 업무 도구대로, 대화는 메신저대로 남으면서
> "그 파일 어디 있었지", "그 일정 누가 맡았지" 같은 질문이 반복됩니다.
>
> **TeamSync**는 팀 단위 협업에 필요한 기능 — 일정, 칸반 보드, 회의록,
> 공지사항, 채팅, 보관함, 알림 — 을 하나의 워크스페이스로 통합하고,
> 그 위에 **팀 내부 데이터를 근거로 답하는 RAG 기반 AI 챗봇**을 얹은
> 협업 관리 웹 서비스입니다.

## Overview

> | 항목 | 내용 |
> | --- | --- |
> | 프로젝트명 | TeamSync |
> | 한 줄 소개 | 소규모 그룹의 팀원 및 프로젝트 관리를 위한 협업 관리 웹 사이트 |
> | 개발 기간 | 2026.06.09 ~ 2026.07.28 (7주) |
> | 팀 구성 | 6명 |
> | 산출물 | 요구사항 정의서 · ERD · 클래스/시퀀스 다이어그램 · 메뉴 구조도 |

- **진행 일정**

> | 단계 | 기간 |
> | --- | --- |
> | 주제 선정 및 기획 | 06.10 ~ 06.12 |
> | 요구사항 분석 | 06.12 ~ 06.16 |
> | ERD 설계 | 06.17 ~ 06.22 |
> | 화면 설계 | 06.23 ~ 06.25 |
> | 기능 구현 | 06.26 ~ 07.20 |
> | 테스트 및 디버깅 | 07.21 ~ 07.28 |

## Tech Stack

> | 구분 | 사용 기술 |
> | --- | --- |
> | Backend | `Java`, `Spring Boot`, `Spring Security`, `Google OAuth2`, `MyBatis` |
> | Realtime | `Spring WebSocket`, `STOMP` |
> | Frontend | `HTML5`, `CSS3`, `JavaScript`, `FullCalendar`, `Chart.js` |
> | Database | `Oracle` |
> | AI | `RAG`, `LLM API (Groq)` |
> | Mail | `JavaMailSender` (이메일 인증 · 팀 초대 발송) |
> | Tools | `Git`, `GitHub`, `ERD Cloud`, `Figma` |

## Team & Roles

> | 이름 | 담당 기능 |
> | --- | --- |
> | 최민영 | 팀 관리 · 공지사항 · 사용자 페이지 · UI 설계 |
> | 조승근 | 팀 칸반보드 |
> | 전상윤 | 회원 관리 · 구글 로그인 · 개인 To-Do |
> | 조익수 | 팀 채팅 · 보관함 |
> | 이진우 | DB 구현 · 알림 · AI 챗봇 · 팀 대시보드 |
> | 홍영준 | 캘린더/스케줄 · 회의록 · 사용자 페이지 · UI 설계 |

## Features

- **계정과 팀**

> | 기능 | 내용 |
> | --- | --- |
> | 회원 인증 | 회원가입, 로그인, 구글 소셜 로그인, 프로필 및 계정 설정, 회원 탈퇴 |
> | 팀 관리 | 팀 생성·수정·삭제, 초대코드 및 이메일 초대, 역할 변경, 강퇴, 위임, 탈퇴 |
> | 팀원 목록 | 팀원 카드 조회, 활동 통계, 가입일·최근 활동일, 역할 변경 및 강퇴 UI |
> | 마이페이지 | 내 프로필과 활동 내역, 참여 팀 목록, 개인 To-Do 등록 및 카테고리 관리 |

- **일정과 업무**

> | 기능 | 내용 |
> | --- | --- |
> | 캘린더 · 일정 | FullCalendar 기반 월간 뷰, 일정 생성·수정·삭제, 상세 모달, 다가오는 일정 |
> | 칸반 보드 | 4단계 컬럼, 드래그 앤 드롭 상태 변경, 체크리스트와 댓글, 태그 필터링, 진행률 |
> | 회의록 | 일정과 연결된 회의록 작성, 목록·상세 조회, 수정과 삭제, PDF 내보내기 |
> | 공지사항 | 공지 작성·수정·삭제, 상단 고정, 조회수 표시, 팀원 전체 알림 자동 발송 |

- **소통과 자료, 현황**

> | 기능 | 내용 |
> | --- | --- |
> | 채팅 · 보관함 | WebSocket STOMP 실시간 송수신, 채널 관리, 파일 첨부, 멘션, 답글, 읽음 처리, 채널별 파일 조회 및 다운로드, 칸반보드 파일 업로드 연동 |
> | 대시보드 | 팀 요약 통계 카드, Chart.js 기반 일정 추이 및 팀원별 완료 카드 차트, 공지사항 확인 |
> | 알림 | 유형별 알림 목록, 미읽음 뱃지, 모두 읽음, 알림에서 초대 직접 처리, 관련 링크 이동 |
> | 챗봇 | 플로팅 위젯 자연어 대화, RAG 기반 협업 정보 조회, 일정 생성, 응답 근거 표시, 로그 저장 |

- **AI 챗봇 설계 원칙**

> - 캘린더, 일정, 칸반 카드, 회의록 등 **팀 내부 데이터를 근거로 응답**합니다.
> - 로그인 사용자의 접근 권한 범위 안에서만 데이터를 조회합니다.
> - 응답 시 **참조한 원본을 함께 표시**하여 사용자가 출처를 확인할 수 있습니다.
> - 근거 데이터가 없으면 추측하지 않고 **정보가 없음을 그대로 응답**합니다.
> - LLM 호출이 타임아웃되거나 사용량 제한에 걸리면 오류 메시지를 안내합니다.
> - 비로그인 사용자에게는 로그인 페이지로 연결되는 버튼을 제공합니다.
> - 모든 대화는 `BOT_LOG` 테이블에 기록됩니다.

## Design Documents

> **1. 요구사항 정의서**
> 14개 도메인, 100여 개 요구사항을 ID 체계로 정의했습니다.
> 각 항목은 `요구사항 설명`, `관련 요구사항`, `전제조건`, `우선순위`를 포함합니다.
>
> | 접두사 | 도메인 | 접두사 | 도메인 |
> | --- | --- | --- | --- |
> | `CM` | 공통 / 회원 | `KB` | 칸반보드 |
> | `TM` | 팀 관리 | `NT` | 공지사항 |
> | `MB` | 팀원 목록 | `NF` | 알림 |
> | `SC` | 캘린더 / 일정 | `DB` | 대시보드 |
> | `MN` | 회의록 | `MP` | 사용자 페이지 |
> | `CHAT` | 채팅 | `TODO` | 개인 To-Do |
> | `STOR` | 보관함 | `AI` | 챗봇 |

> **2. ERD** — 도메인별 테이블 정의서 포함
> **3. 클래스 다이어그램** — 회원관리 / 팀 기능 / 알림 / 챗봇 / 채팅·보관함 / 대시보드 / 칸반보드
> **4. 시퀀스 다이어그램** — 로그인·구글 OAuth, 팀 생성·초대·위임, 공지 작성, 알림 발행, 챗봇 질의, 메시지 전송, 파일 업로드
> **5. 메뉴 구조도** — 서비스 진입 / 메인 홈 / 팀 대시보드 전 경로

## Database

![erd](./assets/erd.png)

> Oracle 기준 **24개 테이블**로 구성되어 있으며, 팀 종속 데이터는 모두
> `TEAM_NUM`을 통해 팀 경계 안에서만 조회되도록 설계했습니다.

<details>
<summary>테이블 목록</summary>

> | 도메인 | 테이블 |
> | --- | --- |
> | 회원 | `USERS` |
> | 개인 To-Do | `TODO_CATEGORY`, `PERSONAL_TODO` |
> | 팀 | `TEAM`, `TEAM_MEMBER` |
> | 팀 초대 | `EMAIL_INVITATION`, `TEAM_INVITE_CODE` |
> | 공지사항 | `NOTICE` |
> | 채팅 | `CHAT_CHANNEL`, `CHAT_MESSAGE`, `CHAT_MENTION`, `CHAT_READ_STATUS` |
> | 보관함 | `FILE_FOLDER`, `CHAT_FILE` |
> | 칸반보드 | `KANBAN_CARD`, `KANBAN_ASSIGN`, `KANBAN_CHECKLIST`, `KANBAN_COMMENT` |
> | 일정 | `SCHEDULE`, `SCHEDULE_ATTENDEE` |
> | 회의록 | `MEETING_MINUTES`, `MEETING_MINUTES_ATTENDEE` |
> | 알림 | `NOTIFICATION` |
> | 챗봇 | `BOT_LOG` |

</details>

## Screenshots

> | 팀 대시보드 | 캘린더 |
> | --- | --- |
> | ![dashboard](./assets/dashboard.png) | ![calendar](./assets/calendar.png) |
>
> | 칸반 보드 | 채팅 · 보관함 |
> | --- | --- |
> | ![kanban](./assets/kanban.png) | ![chat](./assets/chat.png) |
>
> | AI 챗봇 (RAG 응답) | 알림 |
> | --- | --- |
> | ![chatbot](./assets/chatbot.png) | ![notification](./assets/notification.png) |

## Usage

- 저장소 클론

```bash
git clone https://github.com/<org-or-id>/TeamSync.git && cd TeamSync
```

- 데이터베이스 준비

```bash
sqlplus <user>/<password>@<sid> @./db/schema.sql
sqlplus <user>/<password>@<sid> @./db/sample_data.sql
```

- 설정 파일 작성 (`src/main/resources/application.yml`)

```yaml
spring:
  datasource:
    url: jdbc:oracle:thin:@localhost:1521/xe
    username: ${DB_USER}
    password: ${DB_PASSWORD}
  mail:
    username: ${MAIL_USER}
    password: ${MAIL_PASSWORD}
  security:
    oauth2:
      client:
        registration:
          google:
            client-id: ${GOOGLE_CLIENT_ID}
            client-secret: ${GOOGLE_CLIENT_SECRET}

chatbot:
  api-key: ${LLM_API_KEY}
```

- 실행

```bash
./gradlew bootRun
# http://localhost:8080
```

## Project Structure

```
TeamSync/
├── src/main/java/com/teamsync/
│   ├── controller/        # 요청 처리
│   ├── service/           # 비즈니스 로직
│   ├── mapper/            # MyBatis 매퍼 인터페이스
│   ├── vo/                # 데이터 객체
│   ├── config/            # Security, WebSocket, OAuth2 설정
│   └── chatbot/           # RAG 조회 및 LLM 호출
├── src/main/resources/
│   ├── mapper/            # MyBatis XML
│   ├── templates/         # 뷰 템플릿
│   └── static/            # JS, CSS, 이미지
├── db/                    # DDL, 샘플 데이터
├── docs/                  # 요구사항 정의서, ERD, UML
└── assets/                # README 이미지
```

## References

- [Spring Boot Reference Documentation](https://docs.spring.io/spring-boot/index.html)
- [Spring Security OAuth2 Login](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/index.html)
- [Spring WebSocket / STOMP](https://docs.spring.io/spring-framework/reference/web/websocket.html)
- [MyBatis Documentation](https://mybatis.org/mybatis-3/)
- [FullCalendar Documentation](https://fullcalendar.io/docs)
- [Chart.js Documentation](https://www.chartjs.org/docs/latest/)
- Lewis et al., [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](https://arxiv.org/abs/2005.11401)
