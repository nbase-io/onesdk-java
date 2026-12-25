# 변경 기록

이 프로젝트는 [유의적 버전](https://semver.org/lang/ko/)을 따릅니다.

## 1.0.0 — 2026-12-25

첫 공개 버전.

- `OneMessage`(빌더 · `AutoCloseable` · 스레드 안전), Java 11+, 런타임 의존성 없음(`java.net.http` + 내장 JSON)
- 발송 `send` · `sendAsync`(`CompletableFuture`) · `getMessage` · `cancelMessage` — `Idempotency-Key` 자동 생성 · 재시도 내내 유지
- 이벤트 · 사용자 큐 `track` · `upsertUser` — `batchSize`(기본 500) · `flushInterval`(기본 5초)마다 `POST /v1/track`, `close()` 때 남은 큐 전송(데몬 스레드)
- `getUser` · `deleteUser` · `triggerCampaign` · `triggerJourney` · `upsertProducts` · `deleteProduct` · `listTemplates` · `addUnsubscribe` · `removeUnsubscribe` · `listUnsubscribes` · `getStats`
- 요청 타입 `SendRequest`(빌더) · `Target` · `Recipient` · `ChannelMessage`(채널별 팩토리) · `Event` · `User` · `TagOp` · `Product` · `JourneyUser` · `StatsQuery`
- 429 · 5xx · 네트워크 오류 재시도(지수 백오프 0.5초 기준 · 최대 30초 · ±20% 지터, `Retry-After` 존중)
- 예외 계층 `OneMessageException` → `AuthenticationException` · `ValidationException` · `RateLimitException` · `WebhookVerificationException`
- 웹훅 서명 검증 `Webhooks.verify`(HMAC-SHA256, 상수 시간 비교, 시각 허용 범위)
- `MessageQueue` — OneCloud 메시지 큐 접속. `connect` · `declare` · `send`(저장 확인 · 없는 큐 감지) · `consume`(자동 완료 처리 · 실패 시 되돌리기) · `close`. 끊기면 스스로 다시 붙는다. 큐를 쓰는 앱만 `com.rabbitmq:amqp-client` 를 추가한다(선택 의존성)
- `getBalance()` — `GET /v1/balance`. 이번 달 유료 발송 사용량(USD · 과금 단위별 건수) · 월 한도 · 하루 한도 · 유료 발송 가능 여부(`getBilling().getBlockedReason()`) · 워크스페이스 크레딧 → 응답 타입 `Balance`(`MonthToDate` · `MonthlyCap` · `DailyLimit` · `Billing` · `WorkspaceCredit`, 원문은 `getRaw()`)
