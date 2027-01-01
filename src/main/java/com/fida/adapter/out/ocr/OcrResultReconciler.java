package com.fida.adapter.out.ocr;

import com.fida.adapter.out.ocr.GeminiResponseParser.GeminiOrderResult;
import com.fida.adapter.out.ocr.GeminiResponseParser.LabeledValue;
import com.fida.adapter.out.ocr.GeminiResponseParser.OrderTable;
import com.fida.adapter.out.ocr.GeminiResponseParser.RawOrderItem;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

// Gemini 원시 결과의 오판독 보정·이상치 감지 — 알림 없이 경고 문구만 수집하는 순수 로직
@Slf4j
final class OcrResultReconciler {

    // current_cycle_start가 (잔금+보유평가액) 대비 이 배율을 벗어나면 OCR 오판독으로 의심
    private static final BigDecimal CURRENT_CYCLE_START_RATIO_MAX = new BigDecimal("5");
    private static final BigDecimal CURRENT_CYCLE_START_RATIO_MIN = new BigDecimal("0.2");

    // holding_qty 대비 cumulative_qty가 이 배율 이상 벌어지면 Gemini 환각(다른 필드 오독)으로 의심
    private static final int HOLDINGS_MAGNITUDE_MISMATCH_RATIO = 10;

    // 주식에 들어간 돈이 현사이클 시작 금액의 이 비율 이하면 반올림 오차로 본다(평단을 모를 때)
    private static final BigDecimal STOCK_VALUE_TOLERANCE = new BigDecimal("0.01");

    // order_tables 헤더에서 매매 방향을 판별하는 라벨(공백 제거 기준)
    private static final String BUY_LABEL = "매수";
    private static final String SELL_LABEL = "매도";

    record Result(
            ParsedOrder order,
            List<String> warnings, // 알림 대상 경고
            String orderTableError, // order_tables 구조 오류 — 정상이면 null, 있으면 결과를 채택하지 말고 재요청
            String lostHoldings, // 보유 0이 평단·잔금과 모순된 사유 — 정상이면 null, 있으면 재요청하고 끝까지 남으면 전송을 막는다
            String implausibleCycleStart // 현사이클 시작 금액이 추정치와 크게 어긋난 사유 — 정상이면 null, 있으면 전송을 막는다
    ) {
        // 값을 놓친 응답으로 보고 다시 요청할 사유 — 도메인 검증에 걸리거나 보유 0이 평단·잔금과 모순될 때. 없으면 빈 값
        // 금액 이상(implausibleCycleStart)은 넣지 않는다 — 같은 이미지는 다시 물어도 거의 같은 금액을 준다
        Optional<String> rereadReason() {
            return order.findDefect().or(() -> Optional.ofNullable(lostHoldings));
        }

        // 앞 판독과 어긋나는지 — 앞에서 보유를 놓쳤다고 봤는데 다시 읽어도 보유 0이면 증거(평단·잔금)만 사라진 것일 수 있어 믿지 않는다
        boolean contradicts(Result earlier) {
            return order.contradicts(earlier.order)
                    || (earlier.lostHoldings != null && order.holdings() == 0);
        }

        // 도메인 검증과 별개로 전송을 막을 사유 — 없으면 빈 값
        Optional<String> rejection() {
            return Optional.ofNullable(lostHoldings != null ? lostHoldings : implausibleCycleStart);
        }
    }

    static Result reconcile(GeminiOrderResult raw) {
        List<String> warnings = new ArrayList<>(); // 호출자가 알림으로 보낼 경고
        ReadHoldings readHoldings = resolveHoldings(raw, warnings);
        int holdings = readHoldings.quantity();
        BigDecimal currentCycleStart = resolveCurrentCycleStart(raw);
        BigDecimal avgPrice = (holdings == 0) ? null : raw.avgPrice();
        // 헤더 라벨로 매수·매도 표를 구분 — 구조가 어긋나면 방향이 틀린 주문을 막기 위해 오류만 전달
        String orderTableError = validateOrderTables(raw.orderTables());
        List<OrderItem> buyOrders = orderTableError == null ? rowsOf(raw.orderTables(), BUY_LABEL) : List.of();
        List<OrderItem> sellOrders = orderTableError == null ? rowsOf(raw.orderTables(), SELL_LABEL) : List.of();
        // "현사이클 시작"과 "시즌 시작원금" 행을 혼동한 운영 사례 재발 감지
        if (currentCycleStart != null && raw.seasonStartCapital() != null
                && currentCycleStart.compareTo(raw.seasonStartCapital()) == 0) {
            warn(warnings, "current_cycle_start가 season_start_capital과 동일함(" + currentCycleStart
                    + ") — \"현사이클 시작\"/\"시즌 시작원금\" 혼동 파싱 가능성, KISTA 값 확인 필요");
        }
        // 운영 사례(2026-07-30): 이미지 숫자 자체를 오판독해 현사이클 시작이 실제보다 10배 가까이 크게 나온 사례 재발 감지
        String implausibleCycleStart = checkCycleStart(raw, warnings, currentCycleStart, readHoldings, avgPrice);

        ParsedOrder order = new ParsedOrder(buyOrders, sellOrders, currentCycleStart,
                resolveCurrentCycleRealizedPnl(raw, warnings), avgPrice, holdings);
        // holdings=0 & sell 존재 시 OCR 오파싱 가능성 — 원시 응답은 OcrArchive(response-N.txt)에 남는다
        if (order.hasSellWithoutHoldings()) {
            log.warn("holdings=0 인데 SELL 주문 존재 — 원시 결과: {}", raw);
        }
        return new Result(order, List.copyOf(warnings), orderTableError,
                findLostHoldings(raw, order), implausibleCycleStart);
    }

    // 보유를 놓친 채 0으로 보내면 KISTA에 그대로 저장돼 고칠 수 없다 — 평단이나 잔금이 보유 0과 모순되면 사유를 돌려준다
    private static String findLostHoldings(GeminiOrderResult raw, ParsedOrder order) {
        if (order.holdings() != 0) {
            return null;
        }
        boolean hasAvgPrice = isPositive(raw.avgPrice());
        BigDecimal stockValue = estimateStockValue(raw, order);
        if (stockValue == null) {
            // 실제 보유 0인 표(2026-09-21)는 평단도 비어 있었다
            return hasAvgPrice ? lostHoldings("평단 " + raw.avgPrice() + "이 있습니다") : null;
        }
        // 1주라도 들고 있으면 평단만큼 차이가 난다. 평단을 모르면(프롬프트가 보유 0이면 null로 답하게 한다) 자금 대비 비율로 본다
        BigDecimal tolerance = hasAvgPrice
                ? raw.avgPrice().divide(BigDecimal.TWO)
                : order.currentCycleStart().multiply(STOCK_VALUE_TOLERANCE);
        return stockValue.compareTo(tolerance) > 0
                ? lostHoldings("현사이클 시작 " + order.currentCycleStart() + " 중 " + stockValue + "이 주식에 들어가 있습니다")
                : null;
    }

    private static String lostHoldings(String evidence) {
        String reason = "보유 수량이 없거나 0인데 " + evidence + " — 보유 수량이나 금액 오판독 가능성, 이미지와 대조 필요";
        log.warn("{}", reason);
        return reason;
    }

    // 현사이클 자금(시작 금액+실현수익) 중 잔금으로 남지 않은 돈 — 값이 하나라도 없으면 null
    private static BigDecimal estimateStockValue(GeminiOrderResult raw, ParsedOrder order) {
        BigDecimal cashBalance = findRowValue(raw.capitalRows(), "잔금");
        if (cashBalance == null || order.currentCycleStart() == null || order.currentCycleRealizedPnl() == null) {
            return null;
        }
        return order.currentCycleStart().add(order.currentCycleRealizedPnl()).subtract(cashBalance);
    }

    private static void warn(List<String> warnings, String warning) {
        log.warn("{}", warning);
        warnings.add(warning);
    }

    private static List<OrderItem> toOrderItems(List<RawOrderItem> items) {
        if (items == null) return List.of();
        // 빈 행을 객체 대신 null 원소로 응답하는 경우도 빈 행으로 취급
        return items.stream()
                .filter(i -> i != null && (i.price() != null || i.qty() != null))
                .map(i -> OrderItem.of(i.price(), i.qty() != null ? String.valueOf(i.qty()) : null))
                .toList();
    }

    // 헤더(공백 제거)에 "매수"/"매도" 중 정확히 하나만 포함해야 하고, 각 표는 정확히 1개여야 한다
    private static String validateOrderTables(List<OrderTable> tables) {
        List<String> headers = tables == null ? List.of() : tables.stream()
                .map(t -> t == null ? null : t.header()).toList();
        boolean ambiguous = headers.stream().anyMatch(h -> h == null || isBuy(h) == isSell(h));
        long buyCount = headers.stream().filter(h -> h != null && isBuy(h)).count();
        long sellCount = headers.stream().filter(h -> h != null && isSell(h)).count();
        if (headers.isEmpty() || ambiguous || buyCount != 1 || sellCount != 1) {
            return "order_tables 구조 오류(매수가·매도가 표가 각 1개여야 함) — 받은 헤더: " + headers;
        }
        return null;
    }

    private static List<OrderItem> rowsOf(List<OrderTable> tables, String label) {
        return tables.stream()
                .filter(t -> normalize(t.header()).contains(label))
                .findFirst()
                .map(t -> toOrderItems(t.rows()))
                .orElse(List.of());
    }

    private static boolean isBuy(String header) {
        return normalize(header).contains(BUY_LABEL);
    }

    private static boolean isSell(String header) {
        return normalize(header).contains(SELL_LABEL);
    }

    // 라벨·헤더 비교용 — 이미지마다 다른 띄어쓰기를 무시한다
    private static String normalize(String text) {
        return text.replaceAll("\\s+", "");
    }

    // 이미지에서 정한 보유 수량
    private record ReadHoldings(
            int quantity, // 읽지 못했으면 0
            boolean reliable // 읽지 못했거나 두 후보가 크게 모순되면 false — 추정치 계산에 믿고 쓸 수 없다
    ) {}

    private static ReadHoldings resolveHoldings(GeminiOrderResult raw, List<String> warnings) {
        // 이미지의 명시적 누적개수를 우선해 매수개수를 holding_qty로 오인식한 결과를 차단한다.
        // 단, 운영 사례(2026-08-21): "누적개수" 표 자체가 없는 이미지에서 Gemini가 누적실현수익 등
        // 엉뚱한 숫자를 cumulative_qty로 환각 응답한 사례 발견 — 두 값이 10배 이상 벌어지면 신뢰할 수 없는
        // 값으로 보고 명시적 라벨 매칭인 holding_qty를 대신 사용한다.
        // 운영 사례(2026-09-21): "현재 보유 개수" 라벨이 명시적으로 0인 이미지에서도 같은 환각이 재현됨 —
        // holding_qty=0은 유효한 신호(라벨 미발견=null과 구분)이므로 isPositive 대신 null 체크로 비교 대상에 포함한다.
        Integer holdingQty = toQuantity(warnings, raw.holdingQty(), "holding_qty");
        Integer cumulativeQty = toQuantity(warnings, raw.cumulativeQty(), "cumulative_qty");
        if (isPositive(cumulativeQty)) {
            if (holdingQty != null && !cumulativeQty.equals(holdingQty)) {
                boolean implausible = isMagnitudeMismatch(cumulativeQty, holdingQty);
                warn(warnings, "OCR 수량 불일치: holding_qty=" + holdingQty
                        + ", cumulative_qty=" + cumulativeQty
                        + (implausible
                                ? " — 배율 이상으로 cumulative_qty 환각 의심, holding_qty를 최종 보유수량으로 사용"
                                : " — 누적개수를 최종 보유수량으로 사용"));
                if (implausible) {
                    return new ReadHoldings(holdingQty, false);
                }
            }
            return new ReadHoldings(cumulativeQty, true);
        }
        if (holdingQty == null && cumulativeQty == null) {
            // 0으로 기록되면 알림·KISTA에선 실제 0과 구분되지 않는다 — 매도 주문·평단·잔금과 모순되면 막히고, 아니면 경고로 알린다
            warn(warnings, "보유 수량을 읽지 못함(holding_qty·cumulative_qty 모두 없음) — 0으로 기록, KISTA 보유 수량 확인 필요");
            return new ReadHoldings(0, false);
        }
        return new ReadHoldings(holdingQty != null ? holdingQty : cumulativeQty, true);
    }

    // 운영 사례(2026-08-21·09-21·09-28): "누적실현수익 $4,347.11" 같은 금액이 수량 필드로 들어옴 —
    // 소수 부분이 있는 값은 개수일 수 없으므로 수량 후보에서 제외한다
    private static Integer toQuantity(List<String> warnings, BigDecimal value, String field) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0) {
            warn(warnings, "OCR 수량 필드 " + field + "=" + value.toPlainString() + " — 음수라 수량 후보에서 제외");
            return null;
        }
        try {
            return value.intValueExact();
        } catch (ArithmeticException e) {
            warn(warnings, "OCR 수량 필드 " + field + "=" + value.toPlainString()
                    + " — 정수가 아닌 값(금액 오독 의심)이라 수량 후보에서 제외");
            return null;
        }
    }

    private static BigDecimal resolveCurrentCycleStart(GeminiOrderResult raw) {
        // 모델이 전용 필드만 null로 반환한 경우 오른쪽 상단 자금 표의 정확한 라벨 행으로 보정한다.
        if (raw.currentCycleStart() != null) {
            return raw.currentCycleStart();
        }
        if (raw.capitalRows() == null) {
            return null;
        }
        return raw.capitalRows().stream()
                .filter(row -> labelContains(row, "현사이클시작"))
                .map(LabeledValue::value)
                .filter(value -> value != null && value.compareTo(BigDecimal.ZERO) > 0)
                .findFirst()
                .orElse(null);
    }

    // 추정치와 크게 어긋나면 전송을 막을 사유를 돌려준다 — KISTA에는 처음 저장된 값이 남아 나중에 고쳐 보낼 수 없다
    private static String checkCycleStart(GeminiOrderResult raw, List<String> warnings,
                                          BigDecimal currentCycleStart, ReadHoldings holdings, BigDecimal avgPrice) {
        if (currentCycleStart == null) {
            return null;
        }
        String seasonMismatch = describeMismatch(currentCycleStart, raw.seasonStartCapital(), "시즌 시작원금");
        BigDecimal estimate = estimateCapital(raw, holdings, avgPrice);
        // 잔금을 못 읽은 경우(우측 자금 표 전체 누락 등) 시즌 시작원금을 대체 기준선으로 사용
        if (!isPositive(estimate)) {
            if (!isPositive(raw.seasonStartCapital())) {
                warnUnverified(warnings, currentCycleStart);
            }
            return block(seasonMismatch);
        }
        String mismatch = describeMismatch(currentCycleStart, estimate, "잔금+보유평가액 추정치");
        if (isHoldingsValueKnown(holdings, avgPrice)) {
            return block(mismatch);
        }
        // 보유 수량이나 평단을 믿을 수 없으면 추정치도 틀릴 수 있다 — 보통 실제보다 작아져 정상 금액은 커 보이고 너무 작은 금액은 정상으로 보인다
        // 이렇게 작아진 추정치보다도 훨씬 작은 금액은 막는다
        if (mismatch != null && currentCycleStart.compareTo(estimate) < 0) {
            return block(mismatch);
        }
        // 시즌 시작원금보다 너무 작거나, 두 기준 모두에서 너무 크면 막는다
        if (seasonMismatch != null
                && (mismatch != null || currentCycleStart.compareTo(raw.seasonStartCapital()) < 0)) {
            return block(seasonMismatch);
        }
        // 한쪽 기준에서만 너무 크면 어느 쪽이 맞는지 알 수 없어 경고만 한다
        String oneSided = mismatch != null ? mismatch : seasonMismatch;
        if (oneSided != null) {
            warn(warnings, oneSided + "KISTA 값 확인 필요");
        } else if (!isPositive(raw.seasonStartCapital())) {
            // 믿을 수 없는 추정치와만 맞는 것은 검증된 것이 아니다
            warnUnverified(warnings, currentCycleStart);
        }
        return null;
    }

    private static void warnUnverified(List<String> warnings, BigDecimal currentCycleStart) {
        warn(warnings, "current_cycle_start=" + currentCycleStart
                + " 금액을 검증하지 못함(비교할 잔금·보유평가액·시즌 시작원금 부족) — KISTA 값 확인 필요");
    }

    // 잔금 + 보유평가액(평단 기준) — 잔금을 못 읽었으면 null
    private static BigDecimal estimateCapital(GeminiOrderResult raw, ReadHoldings holdings, BigDecimal avgPrice) {
        BigDecimal cashBalance = findRowValue(raw.capitalRows(), "잔금");
        if (cashBalance == null || avgPrice == null) {
            return cashBalance;
        }
        return cashBalance.add(avgPrice.multiply(BigDecimal.valueOf(holdings.quantity())));
    }

    // 기준 금액의 허용 배율을 벗어났을 때의 설명 — 정상이거나 기준 금액이 없으면 null
    private static String describeMismatch(BigDecimal currentCycleStart, BigDecimal basis, String basisLabel) {
        if (!isPositive(basis)) {
            return null;
        }
        BigDecimal ratio = currentCycleStart.divide(basis, 4, RoundingMode.HALF_UP);
        if (ratio.compareTo(CURRENT_CYCLE_START_RATIO_MAX) <= 0 && ratio.compareTo(CURRENT_CYCLE_START_RATIO_MIN) >= 0) {
            return null;
        }
        return "OCR current_cycle_start 이상치 의심: current_cycle_start=" + currentCycleStart
                + ", " + basisLabel + "=" + basis + " (비율=" + ratio + ") — 이미지 오판독 가능성, ";
    }

    private static String block(String mismatch) {
        if (mismatch == null) {
            return null;
        }
        String reason = mismatch + "이미지와 금액 대조 필요"; // 전송을 막으므로 KISTA에는 확인할 값이 없다
        log.warn("{}", reason);
        return reason;
    }

    private static boolean isHoldingsValueKnown(ReadHoldings holdings, BigDecimal avgPrice) {
        return holdings.reliable() && (holdings.quantity() == 0 || isPositive(avgPrice));
    }

    private static BigDecimal resolveCurrentCycleRealizedPnl(GeminiOrderResult raw, List<String> warnings) {
        // 모델이 인접한 "시즌N 실현수익" 행과 혼동해 current_cycle_realized_pnl을 잘못 채우는 사례가 있어,
        // 라벨로 구분되는 performance_rows를 우선 신뢰하고 직접 필드는 라벨 매칭 실패 시 폴백으로만 사용한다.
        BigDecimal fromRows = findRowValue(raw.performanceRows(), "현사이클실현수익");
        if (fromRows == null) {
            return raw.currentCycleRealizedPnl();
        }
        if (raw.currentCycleRealizedPnl() != null && fromRows.compareTo(raw.currentCycleRealizedPnl()) != 0) {
            warn(warnings, "OCR 실현수익 불일치: current_cycle_realized_pnl=" + raw.currentCycleRealizedPnl()
                    + ", performance_rows 기준=" + fromRows + " — \"현사이클 실현수익\"/\"시즌N 실현수익\" 혼동 가능성, performance_rows 값 사용");
        }
        return fromRows;
    }

    // 공백을 무시한 라벨 부분 일치로 첫 번째 non-null 값 조회
    private static BigDecimal findRowValue(List<LabeledValue> rows, String normalizedLabel) {
        if (rows == null) {
            return null;
        }
        return rows.stream()
                .filter(row -> labelContains(row, normalizedLabel))
                .map(LabeledValue::value)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static boolean labelContains(LabeledValue row, String normalizedLabel) {
        return row.label() != null && normalize(row.label()).contains(normalizedLabel);
    }

    private static boolean isPositive(Integer value) {
        return value != null && value > 0;
    }

    private static boolean isPositive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private static boolean isMagnitudeMismatch(int a, int b) {
        return a >= b * (long) HOLDINGS_MAGNITUDE_MISMATCH_RATIO
                || b >= a * (long) HOLDINGS_MAGNITUDE_MISMATCH_RATIO;
    }
}
