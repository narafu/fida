package com.fida.adapter.out.notify;

import com.fida.domain.model.OrderItem;
import com.fida.domain.model.TradingRecord;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// 알림 문구 조립만 한다 — 전송은 TelegramClient
final class TelegramMessages {

    // 실패 사유 한 건의 최대 길이
    private static final int MAX_REASON_LENGTH = 180;

    private TelegramMessages() {
    }

    // KISTA 전송 전에 나가는 알림이라 제목은 판독 완료까지만 말한다
    static String tradingRecord(TradingRecord record) {
        var order = record.order();
        return "✅ Fanding 매매표 판독 완료\n\n" +
               "📅 " + record.date() + "\n\n" +
               "📈 매수:\n" + formatLines(order.buyOrders()) + "\n\n" +
               "📉 매도:\n" + formatLines(order.sellOrders()) + "\n\n" +
               "💵 현사이클 시작: $" + fmt(order.currentCycleStart()) + "\n" +
               "💵 현사이클 실현수익: $" + fmt(order.currentCycleRealizedPnl()) + "\n" +
               "📊 평단: $" + fmt(order.avgPrice()) + " | 보유: " + order.holdings() + "개";
    }

    static String kistaSaved(TradingRecord record, UUID savedId) {
        var order = record.order();
        int totalOrders = order.buyOrders().size() + order.sellOrders().size();
        String idStr = savedId != null ? savedId.toString().substring(0, 8) + "..." : "-";
        return "✅ KISTA 저장 완료\n📅 " + record.date() + "\n🆔 " + idStr + "\n🎫 " + TradingRecord.TICKER + " " + totalOrders + "건";
    }

    static String kistaAlreadyStored(TradingRecord record) {
        return "⚠️ KISTA 주문 중복 (409)\n📅 " + record.date()
                + "\n같은 날짜에 다른 내용의 주문이 이미 저장돼 있어 이번 값은 KISTA에 반영되지 않았습니다."
                + "\nKISTA에는 처음 보낸 값이 남아 있고 이번 매매 알림 값과 다를 수 있습니다.";
    }

    static String applicationFailure(String stage, Throwable cause) {
        var message = new StringBuilder("❌ FIDA 실행 실패\n단계: ").append(stage)
                .append("\n사유: ").append(summarizeReason(cause));
        // 한 실행에서 여러 단계가 실패하면 대표 예외 외 실패는 suppressed에 있다 — 매매 알림 실패 뒤에 KISTA 실패가 가려지지 않도록 함께 알림
        if (cause != null) {
            for (Throwable suppressed : cause.getSuppressed()) {
                message.append("\n추가 실패: ").append(summarizeReason(suppressed));
            }
        }
        return message.toString();
    }

    // 한 번의 판독에서 나온 경고를 한 메시지로 — 한 건이면 예전 문구 그대로, 여러 건이면 줄마다 나열
    static String ocrWarnings(List<String> warnings) {
        String body = warnings.size() == 1 ? warnings.getFirst()
                : warnings.stream().map(w -> "• " + w).collect(Collectors.joining("\n"));
        return "⚠️ OCR 검증 경고\n" + body;
    }

    private static String formatLines(List<OrderItem> items) {
        List<OrderItem> valid = items.stream()
                .filter(i -> i.price() != null)
                .toList();
        if (valid.isEmpty()) return "  없음";
        return IntStream.range(0, valid.size())
                .mapToObj(i -> "  " + (i + 1) + ". $" +
                               valid.get(i).price().toPlainString() +
                               " × " + fmtQty(valid.get(i)))
                .collect(Collectors.joining("\n"));
    }

    private static String fmt(BigDecimal value) {
        return value != null ? value.toPlainString() : "-";
    }

    private static String fmtQty(OrderItem item) {
        if (item.isAll()) return "전부";
        var text = item.quantity().text();
        return text != null ? text : "-";
    }

    // 요약은 예외를 만든 어댑터가 메시지 맨 앞에 붙인다(스크래퍼: "{요약}: {상세}", Gemini 429: GeminiClient 메시지) — 여기선 길이만 자른다
    private static String summarizeReason(Throwable cause) {
        String message = (cause != null && cause.getMessage() != null) ? cause.getMessage() : "알 수 없는 오류";
        return message.length() > MAX_REASON_LENGTH ? message.substring(0, MAX_REASON_LENGTH) + "..." : message;
    }
}
