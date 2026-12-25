# OneSDK for Java

OneCloud **OneMessage** 서버 API 를 Java(· Kotlin)에서 쓰는 공식 SDK 입니다. 푸시 · 문자 · 알림톡 · 이메일 발송, 서버 이벤트 · 사용자 수집, 캠페인 · 여정 트리거, 카탈로그, 수신 거부, 통계, 웹훅 서명 검증을 지원합니다.

- Java 11 이상
- 런타임 의존성 없음(`java.net.http.HttpClient` + 내장 JSON). [메시지 큐](#메시지-큐-접속)를 쓰는 앱만 AMQP 드라이버를 추가합니다
- 스레드 안전, `AutoCloseable`, 비동기 `sendAsync`(`CompletableFuture`)

> **⚠️ 프로세스를 끝내기 전에 반드시 `client.close()` 를 부르세요.**
> `track` · `upsertUser` 는 메모리 큐에 쌓였다가 모아서 보냅니다. `close()`(또는 try-with-resources)를 부르지 않으면 마지막 몇 초 동안의 이벤트가 사라질 수 있습니다.

## 설치

Gradle(Kotlin DSL)

```kotlin
dependencies {
    implementation("im.onecloud:onesdk-java:1.0.0")
}
```

Maven

```xml
<dependency>
  <groupId>im.onecloud</groupId>
  <artifactId>onesdk-java</artifactId>
  <version>1.0.0</version>
</dependency>
```

## 3줄 시작

```java
try (OneMessage client = OneMessage.builder("omk_srv_…").build()) {   // 콘솔 > 연동 의 서버 키
    client.send(SendRequest.builder(Target.userIds("u1")).message(ChannelMessage.push("주문 완료", "곧 출발해요")).build());
}
```

서버 키(`omk_srv_…`)는 서버에만 두세요. 클라이언트 코드 · Git 에 넣으면 안 됩니다. 클라이언트 키(`omk_pub_…`)를 넣으면 빌더에서 바로 `ValidationException`(`code="invalid_request"`)이 납니다.

## 클라이언트 만들기

앱 전체에서 **하나만** 만들어 함께 쓰세요(스레드 안전).

```java
OneMessage client = OneMessage.builder(System.getenv("ONEMESSAGE_SERVER_KEY"))
        .endpoint("https://msg.onecloud.im")     // 기본값
        .timeout(Duration.ofSeconds(10))         // 요청 하나의 시간 제한
        .maxRetries(3)                           // 429 · 5xx · 네트워크 오류 재시도 횟수
        .flushInterval(Duration.ofSeconds(5))    // 이벤트 큐 비우기 주기
        .batchSize(500)                          // 한 번에 보내는 이벤트 · 사용자 수(최대 1000)
        .build();
```

| 빌더 메서드 | 기본 | 설명 |
| --- | --- | --- |
| `endpoint(String)` | `https://msg.onecloud.im` | API 주소 |
| `timeout(Duration)` | 10초 | 요청 시간 제한(연결 시간 제한도 같음) |
| `maxRetries(int)` | 3 | 재시도 횟수(0 이면 재시도 안 함) |
| `flushInterval(Duration)` | 5초 | 큐 비우기 주기 |
| `batchSize(int)` | 500 | 배치 크기(1~1000) |
| `httpClient(HttpClient)` | 새로 만듦 | 프록시 · TLS 등을 직접 설정한 클라이언트 |
| `logger(java.util.logging.Logger)` | `im.onecloud.onesdk` | 재시도 · 전송 실패 로그 |
| `retryBackoff(Duration, Duration)` | 0.5초 · 30초 | 재시도 백오프 기준 · 최대 — 보통 바꿀 필요 없음 |

### Spring 빈

```java
@Configuration
class OneMessageConfig {
    @Bean(destroyMethod = "close")   // 종료할 때 남은 이벤트 전송
    OneMessage oneMessage(@Value("${onemessage.server-key}") String key) {
        return OneMessage.builder(key).build();
    }
}
```

### Kotlin

```kotlin
OneMessage.builder(key).build().use { client ->
    client.send(SendRequest.builder(Target.userIds("u1")).message(ChannelMessage.push("안녕하세요", "첫 메시지")).build())
}
```

## 전체 API

### 발송

```java
SendRequest request = SendRequest.builder(Target.userIds("u1", "u2"))   // Target.all() · segment · filter · userIds · deviceIds · recipients
        .name("12월 장바구니 쿠폰")
        .category(SendRequest.CATEGORY_MARKETING)                        // 또는 CATEGORY_TRANSACTIONAL
        .message(ChannelMessage.push("{{ user.name | default: \"고객\" }}님 쿠폰", "오늘까지").url("myapp://cart"))
        .message(ChannelMessage.alimtalk("tpl_123").variable("coupon", "XMAS10").fallback("lms", "쿠폰이 도착했어요"))
        .message(ChannelMessage.sms("[쇼핑몰] 쿠폰이 도착했어요").from("0212345678"))
        .strategy(SendRequest.STRATEGY_FALLBACK)                          // 보낼 수 있는 첫 채널, 실패하면 다음 채널
        .sendAt(Instant.parse("2026-12-18T01:00:00Z"))                   // 예약(생략하면 즉시)
        .conversion(List.of("order_completed"), 72)
        .build();

SendResult result = client.send(request);                       // Idempotency-Key 자동 생성(재시도 내내 같은 키)
SendResult again  = client.send(request, "cart-coupon-1218");   // 직접 정한 키
result.getId(); result.getStatus(); result.getEstimate();       // snd_…, queued|scheduled, 예상 수신자 수

CompletableFuture<SendResult> future = client.sendAsync(request);

Map<String, Object> status = client.getMessage(result.getId());   // {"id", "status", "counts", "byChannel", ...}
client.cancelMessage(result.getId());                              // 끝난 발송은 409 → OneMessageException
```

채널별 팩토리 — 선택 필드는 돌려받은 객체의 메서드로 채웁니다. 아직 메서드가 없는 새 필드는 `set("키", 값)`.

| 팩토리 | 주요 메서드 |
| --- | --- |
| `ChannelMessage.push(title, body)` | `image` `url` `button(id, label, url)` `data(k, v)` `sound` `badge` `priority` `collapseKey` `androidChannelId` `androidColor` `iosSubtitle` `iosThreadId` `iosInterruptionLevel` `locale(locale, title, body)` |
| `ChannelMessage.webpush(title, body, url)` | `icon` `image` `button(id, label, url)` `requireInteraction` `locale` |
| `ChannelMessage.sms(text)` | `subject` `image(url)` `type(auto\|sms\|lms\|mms)` `from` |
| `ChannelMessage.alimtalk(templateId)` | `variable(k, v)` `variables(map)` `fallback(type, text[, subject])` |
| `ChannelMessage.brandmsg(kind, targeting, text)` | `image(url, link)` `button(name, type, urlMobile, urlPc)` `item(title, image, url)` `fallback` |
| `ChannelMessage.rcs(kind)` | `text` `title` `image` `templateId` `variable` `button(label, type, value)` `fallback` |
| `ChannelMessage.email(subject)` | `html` `text` `preheader` `fromName` `fromEmail` `replyTo` |
| `ChannelMessage.webhook(url)` | `method(POST\|PUT)` `header(name, value)` `body(liquid)` |

주소로 바로 보내기(사용자 없이):

```java
client.send(SendRequest.builder(Target.recipients(Recipient.phone("01012345678").variable("orderNo", "A-1")))
        .category(SendRequest.CATEGORY_TRANSACTIONAL)
        .message(ChannelMessage.sms("주문 {{ vars.orderNo }} 이 접수됐어요"))
        .build());
```

### 이벤트 · 사용자 (큐에 쌓였다가 모아서 전송)

```java
client.track("u1", "order_completed", Map.of("revenue", 39000, "currency", "KRW"));
client.track(Event.builder("u1", "cart_viewed").deviceId("d-1").prop("items", 3).timestamp(Instant.now()).build());

client.upsertUser(User.builder("u1")
        .email("a@example.com").phone("+821012345678").birthDate(LocalDate.of(1990, 1, 2))
        .tag("grade", "VIP")                    // 값 설정(맵)
        .consent("sms", true)
        .build());
client.upsertUser(User.builder("u1")
        .tagOps(TagOp.increment("visit_count"), TagOp.append("interests", "shoes"), TagOp.unset("coupon"))   // 연산
        .build());

client.flush();   // 지금 바로 보내기(실패한 배치가 있으면 마지막 예외를 던짐)
client.close();   // 종료 전 필수
```

- 이벤트마다 중복 제거용 `id`(UUID v4)와 `ts`(만든 시각)를 SDK 가 넣습니다.
- `batchSize` 개가 쌓이면 바로, 아니면 `flushInterval` 마다 백그라운드 **데몬** 스레드(`onesdk-flush-N`)에서 보냅니다. 이 스레드는 JVM 종료를 막지 않습니다.
- 재시도 뒤에도 실패한 배치는 로그를 남기고 버립니다.

### 사용자 · 트리거 · 카탈로그 · 기타

```java
client.getUser("u1");        // {"userId", "userKey", "profile", "tags", "consent", "devices", ...}
client.deleteUser("u1");     // 개인정보 삭제 → {"deleted": true}

client.triggerCampaign("cmp_123", List.of(Recipient.user("u1").variable("orderNo", "A-1"), Recipient.email("a@example.com")));
client.triggerCampaign("cmp_123", recipients, "order-A-1");                 // 직접 정한 Idempotency-Key
client.triggerJourney("jrn_123", List.of(JourneyUser.of("u2", Map.of("plan", "pro"))));
client.triggerJourney("jrn_123", "u1", "u3");

client.upsertProducts(Product.builder("p1").name("겨울 패딩").price(129000).salePrice(99000).currency("KRW")
        .url("https://shop.example.com/p1").image("https://shop.example.com/p1.jpg").stock(12).category("outer").build());
client.deleteProduct("p1");

client.listTemplates("alimtalk");                       // {"items": [...]}
client.addUnsubscribe("sms", "01012345678");
client.removeUnsubscribe("sms", "01012345678");
Map<String, Object> page = client.listUnsubscribes("sms", null, 200);   // {"items", "nextCursor"}
client.getStats(StatsQuery.builder().from(Instant.parse("2026-12-01T00:00:00Z")).to(Instant.now())
        .interval("day").campaignId("cmp_123").channel("push").build());
```

응답은 서버 JSON 그대로 `Map<String, Object>` 입니다(객체 → `Map`, 배열 → `List`, 정수 → `Long`, 실수 → `Double`).

### 사용량 · 한도 (`getBalance`)

`GET /v1/balance` — 이번 달 유료 발송 사용량 · 월 한도 · 하루 한도 · 지금 유료 채널로 보낼 수 있는지 · 워크스페이스 크레딧을 `Balance` 로 돌려줍니다. 큰 발송 전에 확인하세요.

```java
Balance b = client.getBalance();
System.out.printf("이번 달 $%.2f · 오늘 남은 건수 %d%n", b.getMonthToDate().getPaidCharges(), b.getDailyLimit().getRemaining());
if (!b.getBilling().canSendPaid()) {
    // billing_required · billing_locked · monthly_cap · daily_limit · app_suspended
    System.out.println("유료 발송이 막혔습니다: " + b.getBilling().getBlockedReason());
}
```

- 금액은 모두 USD 입니다. `getMonthToDate().getCounts()` 는 과금 단위(`sms` · `lms` · `alimtalk` …)별 건수이고 비어 있을 수 있습니다.
- 월 한도를 정하지 않았으면 `getMonthlyCap().getLimit()` · `getRemaining()` 이 `null` 입니다. 시각은 ISO 8601 문자열입니다.
- `getWorkspaceCredit()` 은 `null` 일 수 있습니다(`getRemaining()` 은 크레딧 잔액, `getApplicable()` 은 그중 청구서에 쓸 수 있는 금액). 원문 JSON 은 `getRaw()`.

### 웹훅 서명 검증

콘솔 > 설정 > 웹훅에서 받은 비밀(`whsec_…`)로 `OneMessage-Signature` 헤더를 확인합니다. **본문은 파싱하기 전 원문 그대로** 넘기세요.

```java
@PostMapping("/onemessage/webhook")
ResponseEntity<Void> webhook(@RequestBody String rawBody,
                             @RequestHeader(Webhooks.SIGNATURE_HEADER) String signature) {
    WebhookEvent event;
    try {
        event = Webhooks.verify(rawBody, signature, webhookSecret);   // 기본 허용 범위 300초
    } catch (WebhookVerificationException e) {
        return ResponseEntity.badRequest().build();
    }
    if (alreadyProcessed(event.getId())) return ResponseEntity.ok().build();   // 재시도 때 같은 id
    handle(event.getType(), event.getData());
    return ResponseEntity.ok().build();
}
```

`Webhooks.verify(rawBody, header, secret, toleranceSec, now)` — `byte[]` 본문도 받습니다. `OneMessage.verifyWebhook(...)` 으로도 부를 수 있습니다.

## 메시지 큐 접속

콘솔에서 만든 [메시지 큐](https://docs.onecloud.im/queue/overview/)에 접속해 보내고 받습니다. AMQP 드라이버를 함께 추가하세요.

```kotlin
dependencies {
    implementation("im.onecloud:onesdk-java:1.0.0")
    implementation("com.rabbitmq:amqp-client:5.39.0")
}
```

앱의 환경 변수에 `AMQP_URL` = `${{큐이름.AMQP_URL}}` 을 넣으면 주소를 코드에 적지 않아도 됩니다. 큐는 **같은 프로젝트의 앱에서만** 접속됩니다.

```java
MessageQueue mq = MessageQueue.connect();        // AMQP_URL
mq.declare("orders");                            // 없으면 만든다
mq.send("orders", Map.of("id", "A-1"));          // 큐가 저장했다고 답할 때까지 기다린다

mq.consume("orders", m -> {
    handle(m.jsonMap());                         // 끝나면 완료, 예외를 던지면 잠시 뒤 다시 받는다
}, new QueueConsumeOptions().prefetch(10));

Runtime.getRuntime().addShutdownHook(new Thread(mq::close)); // 처리 중인 메시지를 마치고 끊는다
```

| 메서드 | 하는 일 |
| --- | --- |
| `MessageQueue.connect([url][, MessageQueueOptions])` | 접속. `name`(콘솔에 보일 이름) · `timeout` · `maxReconnectDelay` · `logger` |
| `declare(queue[, QueueDeclareOptions])` | 큐 만들기. `type` · `maxLength` · `messageTtl` · `deliveryLimit` · `deadLetterQueue` |
| `send(queue, body[, QueueSendOptions])` | 보내기. `Map` · `List` 등은 JSON 으로 바꾼다. 메시지 ID 를 돌려준다. `messageId` · `correlationId` · `contentType` · `header` · `ttl` |
| `consume(queue, handler[, QueueConsumeOptions])` | 받기. `prefetch` · `retryDelay`. 돌려준 `stop()` 으로 멈춘다 |
| `close()` | 처리 중인 메시지를 마치고 끊기 |

- `connect` 는 앱에서 한 번만 하고 함께 쓰세요(스레드 안전). 접속이 끊기면 스스로 다시 붙고 받던 큐를 이어서 받습니다.
- 처리 함수는 `prefetch` 개까지 여러 스레드에서 동시에 불립니다. `consume` 은 바로 돌아오고, `close()` 를 부를 때까지 접속 스레드가 JVM 을 살려 둡니다. 처리 함수 안에서 `stop()` · `close()` 를 부르지 마세요.
- `close()` 를 부르면 새 메시지는 받지 않지만, 처리 중인 함수가 끝날 때까지 `send` 는 그대로 됩니다(받아서 다른 큐로 넘기는 앱). 다 끝난 뒤의 `send` 는 `closed` 입니다.
- 같은 메시지를 두 번 받을 수 있습니다. `m.getId()` 로 이미 처리했는지 확인하세요.
- 실패가 처리 실패 허용 횟수(기본 20번)를 넘으면 메시지가 큐에서 빠집니다. `deadLetterQueue` 를 정해 두면 그 큐로 옮깁니다.
- 오류는 `MessageQueueException` 이고 `getCode()` 로 구분합니다: `invalid_request` · `driver_missing` · `connect_failed` · `unauthorized` · `queue_not_found` · `queue_mismatch` · `not_confirmed` · `timeout` · `closed`. `not_confirmed` 와 `timeout` 은 저장됐을 수도 있으니 다시 보낼 때 같은 `messageId` 를 쓰세요.

## 예외

모두 unchecked(`RuntimeException`)입니다.

| 예외 | 언제 |
| --- | --- |
| `OneMessageException` | 모든 오류의 부모. `getStatus()` · `getCode()` · `getErrorMessage()` · `getRequestId()` · `getDetails()` |
| `AuthenticationException` | 401 · 403 (키 없음 · 틀림 · 폐기, 키 종류 불일치) |
| `ValidationException` | 400 · 422 (요청 형식, 템플릿 미승인 등). 보내기 전에 SDK 가 막은 입력 오류(null · 빈 값 · 범위)는 `status=0`, `code="invalid_request"` |
| `RateLimitException` | 429, `getRetryAfter()`(`Duration`) |
| `WebhookVerificationException` | 웹훅 서명 · 시각 검증 실패 |

네트워크 오류로 끝내 실패하면 `OneMessageException(status=0, code="network_error")` 이고 원래 예외는 `getCause()` 에 있습니다. `close()` 뒤에 `track` 하면 `code="closed"` 입니다. `sendAsync` 는 같은 예외로 future 를 실패시킵니다(`ExecutionException.getCause()`).

### 재시도 규칙

- 429 · 5xx · 네트워크 오류만 재시도합니다(최대 `maxRetries` 번). 다른 4xx 는 바로 예외.
- 대기: 지수 백오프 0.5초 · 1초 · 2초 …(최대 30초, ±20% 지터). 429 는 `Retry-After` 와 백오프 중 큰 값.
- `send` · `triggerCampaign` 은 재시도 내내 같은 `Idempotency-Key` 를 보내 중복 발송되지 않습니다(키를 안 주면 UUID v4 자동 생성). 다른 메서드에는 붙이지 않습니다.

## 빌드

```bash
./gradlew build                                   # 컴파일 · 시험 · jar · sources · javadoc
./gradlew publishAllPublicationsToLocalRepository # build/repo 에 Maven 배포물 만들기
```

## 문제 해결

- **이벤트가 안 보여요** — 종료 전에 `close()` 를 불렀는지 확인하세요(Spring 은 `destroyMethod = "close"`). 서버리스 함수는 요청 끝에 `flush()`.
- **`AuthenticationException`** — 서버 키가 맞는지, 폐기되지 않았는지 확인하세요.
- **`ValidationException`** — `getDetails()` 에 틀린 필드(`path`)가 나옵니다.
- **`RateLimitException`** — 서버 키는 초당 2,000요청(`send` 는 초당 1,000)입니다. 수신자를 `Target` 하나에 모아 보내세요.
- **웹훅 서명이 맞지 않아요** — 본문을 객체로 받았다가 다시 직렬화하면 바이트가 달라집니다. `String`/`byte[]` 원문을 받으세요.
- **로그 보기** — `Logger.getLogger("im.onecloud.onesdk").setLevel(Level.FINE)` 또는 `logger(...)` 로 직접 넣기.
- **문의할 때** — 예외의 `getRequestId()` 를 함께 알려 주세요.

## 라이선스

MIT © OneCloud
