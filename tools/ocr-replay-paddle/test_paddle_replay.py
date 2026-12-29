# paddle_replay.build_result 단위 테스트 — PaddleOCR 없이 가짜 판독 상자로 행 묶기만 확인한다
# 실행: python3 -I tools/ocr-replay-paddle/test_paddle_replay.py
import importlib.util
import unittest
from pathlib import Path

_spec = importlib.util.spec_from_file_location("paddle_replay", Path(__file__).with_name("paddle_replay.py"))
pr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(pr)


def tok(x, y, text, w=None):
    # 글자당 12px 폭, 높이 20px 상자
    w = w if w is not None else max(12, 12 * len(text))
    return {"text": text, "score": 0.99, "box": [x, y, x + w, y + 20]}


# 좌우로 나란한 매수·매도 블록, 날짜형 "현사이클시작", 연도가 붙은 시작원금, 배수 예시 섹션
SIDE_BY_SIDE = [
    tok(10, 50, "현사이클시작"), tok(120, 50, "7/10"),
    tok(400, 50, "2026 시작원금 $"), tok(580, 50, "10,000.00"),
    tok(400, 90, "현사이클"), tok(452, 90, "시작", w=24), tok(480, 90, "$"), tok(500, 90, "11,783.18"),
    tok(400, 130, "잔금 $"), tok(500, 130, "8,283.77"),
    tok(10, 200, "Limit Vwap"),
    tok(10, 230, "매수가"), tok(120, 230, "개수"), tok(300, 230, "매도가"), tok(410, 230, "개수"),
    tok(10, 260, "64.10"), tok(120, 260, "10"), tok(300, 260, "70.50"), tok(410, 260, "5"),
    tok(10, 290, "63.20"), tok(120, 290, "15"), tok(300, 290, "-"), tok(410, 290, "-"),
    tok(10, 320, "-"), tok(120, 320, "-"), tok(300, 320, "75.00"), tok(410, 320, "남은전부"),
    tok(10, 400, "평단"), tok(120, 400, "64.684"), tok(300, 400, "종가"), tok(410, 400, "65.23"),
    tok(10, 430, "현사이클 실현수익 $"), tok(250, 430, "545.20"), tok(300, 430, "당일실현 $", w=60), tok(410, 430, "-"),
    tok(10, 460, "누적개수"), tok(120, 460, "200"),
    tok(10, 520, "3 배수 예시"),
    tok(10, 550, "누적개수"), tok(120, 550, "999"),
]

# 위아래로 쌓인 두 블록, 라벨과 값이 한 토큰으로 붙은 경우, 보유개수 0
STACKED = [
    tok(10, 30, "원금 10,000 달러로 시즌1 시작합니다", w=400),
    tok(10, 100, "Limit Vwap"),
    tok(10, 130, "매도가"), tok(120, 130, "개수"),
    tok(10, 160, "$80.00"), tok(120, 160, "ALL"),
    tok(10, 220, "Limit Vwap"),
    tok(10, 250, "매수가"), tok(120, 250, "개수"),
    tok(10, 280, "-"), tok(120, 280, "-"),
    tok(10, 340, "현재 보유 개수 0", w=200),
    tok(10, 370, "현사이클 시작 $"), tok(200, 370, "9,500.5"),
]


class BuildResultTest(unittest.TestCase):

    def test_side_by_side_blocks(self):
        r = pr.build_result(SIDE_BY_SIDE)
        tables = {t["header"]: t["rows"] for t in r["order_tables"]}
        self.assertEqual(set(tables), {"매수가", "매도가"})
        self.assertEqual(tables["매수가"], [{"price": 64.1, "qty": 10}, {"price": 63.2, "qty": 15},
                                         {"price": None, "qty": None}])
        self.assertEqual(tables["매도가"], [{"price": 70.5, "qty": 5}, {"price": None, "qty": None},
                                         {"price": 75, "qty": "ALL"}])

    def test_capital_ignores_date_form_and_year(self):
        r = pr.build_result(SIDE_BY_SIDE)
        self.assertEqual(r["current_cycle_start"], 11783.18)
        self.assertEqual(r["season_start_capital"], 10000)
        labels = [row["label"] for row in r["capital_rows"]]
        self.assertNotIn("현사이클시작", labels)

    def test_performance_and_quantity(self):
        r = pr.build_result(SIDE_BY_SIDE)
        self.assertEqual(r["avg_price"], 64.684)
        self.assertEqual(r["current_cycle_realized_pnl"], 545.2)
        # 배수 예시 섹션의 누적개수(999)는 무시
        self.assertEqual(r["cumulative_qty"], 200)
        daily = next(row for row in r["performance_rows"] if "당일" in row["label"])
        self.assertIsNone(daily["value"])

    def test_stacked_blocks_and_merged_label_value(self):
        r = pr.build_result(STACKED)
        tables = [(t["header"], t["rows"]) for t in r["order_tables"]]
        self.assertEqual(tables, [("매도가", [{"price": 80, "qty": "ALL"}]),
                                  ("매수가", [{"price": None, "qty": None}])])
        self.assertEqual(r["holding_qty"], 0)
        self.assertEqual(r["current_cycle_start"], 9500.5)
        # 시작원금 행이 없으면 상단 안내문 금액
        self.assertEqual(r["season_start_capital"], 10000)

    def test_number_rules(self):
        self.assertIsNone(pr.to_number("7/10"))
        self.assertEqual(pr.to_number("$1,234.56"), 1234.56)
        self.assertEqual(pr.to_number("-$12.50"), -12.5)
        self.assertEqual(pr.to_number("($12.50)"), -12.5)
        self.assertIsNone(pr.trailing_number("2026 시작원금 $"))
        self.assertEqual(pr.parse_qty("남은 전부"), "ALL")


if __name__ == "__main__":
    unittest.main()
