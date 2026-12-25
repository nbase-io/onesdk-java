package im.onecloud.onesdk;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code GET /v1/balance} 결과 — 이번 달 유료 발송 사용량 · 월 한도 · 하루 한도 · 지금 유료 채널로 보낼 수 있는지 · 워크스페이스 크레딧.
 * 금액은 {@link #getCurrency()}(USD) 기준이고, 시각은 ISO 8601 문자열이다.
 */
public final class Balance {
    private final Map<String, Object> raw;
    private final MonthToDate monthToDate;
    private final MonthlyCap monthlyCap;
    private final DailyLimit dailyLimit;
    private final Billing billing;
    private final WorkspaceCredit workspaceCredit;

    Balance(Map<String, Object> raw) {
        this.raw = Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        this.monthToDate = new MonthToDate(Json.asMap(raw.get("monthToDate")));
        this.monthlyCap = new MonthlyCap(Json.asMap(raw.get("monthlyCap")));
        this.dailyLimit = new DailyLimit(Json.asMap(raw.get("dailyLimit")));
        this.billing = new Billing(Json.asMap(raw.get("billing")));
        Object wc = raw.get("workspaceCredit");
        this.workspaceCredit = wc instanceof Map ? new WorkspaceCredit(Json.asMap(wc)) : null;
    }

    /** 금액 통화({@code USD}). */
    public String getCurrency() {
        return str(raw, "currency");
    }

    /** 계산 시각(ISO 8601). */
    public String getAsOf() {
        return str(raw, "asOf");
    }

    /** 이번 달(UTC 1일 0시부터) 유료 발송 사용량. */
    public MonthToDate getMonthToDate() {
        return monthToDate;
    }

    /** 월 사용 한도(USD). */
    public MonthlyCap getMonthlyCap() {
        return monthlyCap;
    }

    /** 하루 유료 발송 건수 한도(앱 시간대 기준). */
    public DailyLimit getDailyLimit() {
        return dailyLimit;
    }

    /** 지금 유료 채널로 보낼 수 있는지. */
    public Billing getBilling() {
        return billing;
    }

    /** 워크스페이스 크레딧. 알 수 없으면 null. */
    public WorkspaceCredit getWorkspaceCredit() {
        return workspaceCredit;
    }

    /** 응답 JSON 전체. */
    public Map<String, Object> getRaw() {
        return raw;
    }

    @Override
    public String toString() {
        return "Balance{currency=" + getCurrency() + ", paidCharges=" + monthToDate.getPaidCharges()
                + ", canSendPaid=" + billing.canSendPaid() + ", blockedReason=" + billing.getBlockedReason() + "}";
    }

    /** 이번 달(UTC 1일 0시부터) 유료 발송 사용량. */
    public static final class MonthToDate {
        private final Map<String, Object> raw;
        private final Map<String, Long> counts;

        MonthToDate(Map<String, Object> raw) {
            this.raw = raw;
            Map<String, Long> c = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : Json.asMap(raw.get("counts")).entrySet()) {
                if (e.getValue() instanceof Number) c.put(e.getKey(), ((Number) e.getValue()).longValue());
            }
            this.counts = Collections.unmodifiableMap(c);
        }

        /** 집계 시작 시각(UTC 월초, ISO 8601). */
        public String getFrom() {
            return str(raw, "from");
        }

        /** {@link #getFrom()} 이후 유료 채널에 청구된 금액(USD). */
        public double getPaidCharges() {
            Double v = dbl(raw, "paidCharges");
            return v == null ? 0 : v;
        }

        /**
         * 과금 단위({@code sms} · {@code lms} · {@code mms} · {@code alimtalk} · {@code brandmsg_friend} · {@code brandmsg_ad} ·
         * {@code rcs_sms} · {@code rcs_lms} · {@code rcs_mms} · {@code rcs_tpl} · {@code email} · {@code fax} · {@code sms_global} …)별 건수.
         * 비어 있을 수 있다.
         */
        public Map<String, Long> getCounts() {
            return counts;
        }

        @Override
        public String toString() {
            return "MonthToDate{from=" + getFrom() + ", paidCharges=" + getPaidCharges() + ", counts=" + counts + "}";
        }
    }

    /** 월 사용 한도(USD). 한도를 정하지 않았으면 {@link #getLimit()} · {@link #getRemaining()} 모두 null. */
    public static final class MonthlyCap {
        private final Map<String, Object> raw;

        MonthlyCap(Map<String, Object> raw) {
            this.raw = raw;
        }

        /** 한도 금액. 없으면 null. */
        public Double getLimit() {
            return dbl(raw, "limit");
        }

        /** 남은 금액(0 아래로 내려가지 않음). 한도가 없으면 null. */
        public Double getRemaining() {
            return dbl(raw, "remaining");
        }

        @Override
        public String toString() {
            return "MonthlyCap{limit=" + getLimit() + ", remaining=" + getRemaining() + "}";
        }
    }

    /** 하루 유료 발송 건수 한도 — 앱 시간대 기준. */
    public static final class DailyLimit {
        private final Map<String, Object> raw;

        DailyLimit(Map<String, Object> raw) {
            this.raw = raw;
        }

        public long getLimit() {
            return lng(raw, "limit");
        }

        public long getUsed() {
            return lng(raw, "used");
        }

        public long getRemaining() {
            return lng(raw, "remaining");
        }

        /** 앱 시간대(IANA, 예: {@code Asia/Seoul}). */
        public String getTimezone() {
            return str(raw, "timezone");
        }

        /** 다음 초기화 시각 = 앱 시간대의 다음 자정(ISO 8601). */
        public String getResetsAt() {
            return str(raw, "resetsAt");
        }

        @Override
        public String toString() {
            return "DailyLimit{limit=" + getLimit() + ", used=" + getUsed() + ", remaining=" + getRemaining() + "}";
        }
    }

    /** 지금 유료 채널로 보낼 수 있는지. */
    public static final class Billing {
        private final Map<String, Object> raw;

        Billing(Map<String, Object> raw) {
            this.raw = raw;
        }

        /** 유료 채널로 보낼 수 있으면 true. */
        public boolean canSendPaid() {
            return Boolean.TRUE.equals(raw.get("canSendPaid"));
        }

        /**
         * 막힌 이유 — {@code billing_required}, {@code billing_locked}, {@code monthly_cap}, {@code daily_limit}, {@code app_suspended}.
         * 막히지 않았으면 null.
         */
        public String getBlockedReason() {
            return str(raw, "blockedReason");
        }

        /** 안내 문장(영어). 없으면 null. */
        public String getMessage() {
            return str(raw, "message");
        }

        @Override
        public String toString() {
            return "Billing{canSendPaid=" + canSendPaid() + ", blockedReason=" + getBlockedReason() + "}";
        }
    }

    /** 워크스페이스 크레딧 — 금액은 {@link #getCurrency()} 의 주 단위(USD 면 달러). */
    public static final class WorkspaceCredit {
        private final Map<String, Object> raw;

        WorkspaceCredit(Map<String, Object> raw) {
            this.raw = raw;
        }

        public String getCurrency() {
            return str(raw, "currency");
        }

        /** 크레딧 잔액. */
        public double getRemaining() {
            Double v = dbl(raw, "remaining");
            return v == null ? 0 : v;
        }

        /** 그중 청구서에 쓸 수 있는 금액. */
        public double getApplicable() {
            Double v = dbl(raw, "applicable");
            return v == null ? 0 : v;
        }

        /** 갱신 시각(ISO 8601). */
        public String getUpdatedAt() {
            return str(raw, "updatedAt");
        }

        @Override
        public String toString() {
            return "WorkspaceCredit{currency=" + getCurrency() + ", remaining=" + getRemaining() + ", applicable=" + getApplicable() + "}";
        }
    }

    // ───────────────────────── 내부 ─────────────────────────

    private static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /** JSON 숫자(Long 또는 Double) → Double. 없거나 null 이면 null. */
    private static Double dbl(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Number ? ((Number) v).doubleValue() : null;
    }

    private static long lng(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Number ? ((Number) v).longValue() : 0L;
    }
}
