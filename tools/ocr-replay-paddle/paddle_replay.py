# PaddleOCR 재생 비교 도구 — 보관 이미지(ocr-archive)를 PaddleOCR로 읽어 Gemini 응답과 같은 JSON으로 만든다
# 채점은 OcrReplayRunner(OCR_REPLAY_COMBOS에 paddle)가 운영과 같은 Parser·Reconciler로 한다
# 운영 코드 경로와 무관한 비교용 도구다. 텍스트 → 주문 행 묶기는 비교에 필요한 최소 구현
#
# 실행 예 (fida 저장소 루트에서):
#   python3 -m venv ~/.venvs/fida-paddle && ~/.venvs/fida-paddle/bin/pip install -r tools/ocr-replay-paddle/requirements.txt
#   ~/.venvs/fida-paddle/bin/python -I tools/ocr-replay-paddle/paddle_replay.py --archive ~/fida-ocr-replay/ocr-archive --out build/ocr-replay
#
# 출력 (모두 OUT 아래, git 금지 — 값이 들어 있다):
#   responses/<사례>/paddle--paddleocr.txt  OcrReplayRunner가 읽는 응답(Gemini 응답과 같은 JSON 형식)
#   paddle/<사례>/tokens.json               PaddleOCR 원시 판독(글자·신뢰도·상자) — 숫자 판독률 계산과 오류 원인 확인용
#   paddle-metrics.json                     사례별 처리 시간·최대 메모리(값 없음)

import argparse
import hashlib
import json
import platform
import re
import resource
import statistics
import sys
import time
from pathlib import Path

# OcrReplayRunner의 paddle 조합 모델 이름과 같아야 캐시 파일을 찾는다
MODEL_TAG = "paddleocr"
DATE_DIR = re.compile(r"^\d{4}-\d{2}-\d{2}$")
IMAGE_FILE = re.compile(r"^image-(\d+)\.bin$")
# 숫자 하나: 앞뒤 $·쉼표·공백을 지운 뒤 판정. 7/10 같은 날짜·분수는 숫자로 보지 않는다
NUMBER = re.compile(r"^[-−]?\d+(?:\.\d+)?$")
NUMBER_IN_TEXT = re.compile(r"[-−]?\$?\s?\d[\d,]*(?:\.\d+)?")
HANGUL = re.compile(r"[가-힣]")
DASHES = {"-", "—", "–", "−", "ㅡ"}
# 상단 안내문 "원금 N 달러로 ... 시작" (season_start_capital 대체값)
GUIDE_CAPITAL = re.compile(r"원금\s*\$?\s*([\d,]+(?:\.\d+)?)\s*달러")


# ── 사례 수집 (OcrReplayRunner.loadCases와 같은 규칙) ────────────────

def load_cases(root):
    # <root>/<yyyy-MM-dd>/<HHmmss>/image-N.bin — 같은 이미지로 다시 돌린 실행은 첫 건만
    cases, seen = [], set()
    for date in sorted(p for p in root.iterdir() if p.is_dir() and DATE_DIR.match(p.name)):
        for run in sorted(p for p in date.iterdir() if p.is_dir()):
            images = sorted((p for p in run.iterdir() if IMAGE_FILE.match(p.name)),
                            key=lambda p: int(IMAGE_FILE.match(p.name).group(1)))
            data = [p.read_bytes() for p in images]
            if not data:
                continue
            digest = hashlib.sha256(b"".join(data)).hexdigest()
            if digest in seen:
                continue
            seen.add(digest)
            cases.append((f"{date.name}_{run.name}", run, data))
    return cases


# ── PaddleOCR 판독 ──────────────────────────────────────────────

class PaddleEngine:
    # 한국어 인식 모델(PP-OCRv5 korean). 문서 방향·왜곡 보정은 캡처 이미지라 끈다
    def __init__(self, device):
        from paddleocr import PaddleOCR
        self.ocr = PaddleOCR(lang="korean", device=device,
                             use_doc_orientation_classify=False,
                             use_doc_unwarping=False,
                             use_textline_orientation=False)

    def read(self, image_bytes):
        import cv2
        import numpy as np
        img = cv2.imdecode(np.frombuffer(image_bytes, np.uint8), cv2.IMREAD_COLOR)
        if img is None:
            raise ValueError("이미지를 열 수 없음")
        tokens = []
        for res in self.ocr.predict(img):
            for text, score, box in zip(res["rec_texts"], res["rec_scores"], res["rec_boxes"]):
                if text and text.strip():
                    x0, y0, x1, y1 = (float(v) for v in box)
                    tokens.append({"text": text.strip(), "score": round(float(score), 4),
                                   "box": [x0, y0, x1, y1]})
        return tokens


# ── 판독 결과 → Gemini 응답 형식 ─────────────────────────────────

def compact(text):
    return re.sub(r"\s+", "", text)


def to_number(text):
    # 토큰 전체가 숫자 하나일 때만 값 — "$1,234.56", "-12.5"
    t = compact(text).replace("$", "").replace(",", "").replace("−", "-")
    if t.startswith("(") and t.endswith(")"):
        t = "-" + t[1:-1]
    return float(t) if NUMBER.match(t) else None


def trailing_number(text):
    # 라벨과 값이 한 토큰으로 붙은 경우("평단 64.684") — 마지막 한글 뒤의 숫자만 본다(“2026 시작원금”의 2026 제외)
    last = None
    for m in HANGUL.finditer(text):
        last = m
    if last is None:
        return None
    rest = text[last.end():].strip(" :|$")
    return to_number(rest) if rest else None


def is_dash(text):
    return compact(text) in DASHES


def num_out(v):
    # 정수면 정수로 — 수량 필드가 "3.0"으로 나가면 Reconciler가 정수가 아닌 값으로 본다
    if v is None:
        return None
    return int(v) if float(v).is_integer() else v


class Layout:
    # 판독 상자를 줄로 묶는다 — 세로 중심이 줄 높이의 절반 안이면 같은 줄
    def __init__(self, tokens):
        self.tokens = [dict(t, xc=(t["box"][0] + t["box"][2]) / 2, yc=(t["box"][1] + t["box"][3]) / 2,
                            h=max(1.0, t["box"][3] - t["box"][1])) for t in tokens]
        self.line_h = statistics.median([t["h"] for t in self.tokens]) if self.tokens else 1.0
        self.lines = []
        for t in sorted(self.tokens, key=lambda t: t["yc"]):
            if self.lines and abs(self.lines[-1]["yc"] - t["yc"]) < self.line_h * 0.5:
                line = self.lines[-1]
                line["items"].append(t)
                line["yc"] = statistics.mean(i["yc"] for i in line["items"])
            else:
                self.lines.append({"yc": t["yc"], "items": [t]})
        for i, line in enumerate(self.lines):
            line["items"] = self._merge_words(sorted(line["items"], key=lambda t: t["box"][0]))
            line["index"] = i
            for t in line["items"]:
                t["line"] = i
        self.tokens = [t for line in self.lines for t in line["items"]]

    def _merge_words(self, items):
        # 띄어쓰기에서 갈라진 라벨("현사이클" + "시작")을 하나로 — 숫자 없는 한글 토큰끼리, 간격이 좁을 때만
        merged = []
        for t in items:
            prev = merged[-1] if merged else None
            if (prev is not None and HANGUL.search(prev["text"]) and HANGUL.search(t["text"])
                    and not re.search(r"\d", prev["text"] + t["text"])
                    and t["box"][0] - prev["box"][2] < self.line_h * 0.8):
                box = [prev["box"][0], min(prev["box"][1], t["box"][1]), t["box"][2], max(prev["box"][3], t["box"][3])]
                merged[-1] = dict(prev, text=prev["text"] + " " + t["text"], box=box,
                                  score=min(prev["score"], t["score"]), xc=(box[0] + box[2]) / 2)
            else:
                merged.append(t)
        return merged

    def right_of(self, token):
        # 같은 줄에서 바로 오른쪽 토큰 하나 — "$"·"|"만 있는 토큰은 건너뛴다
        items = self.lines[token["line"]]["items"]
        after = [t for t in items if t["box"][0] >= token["box"][2] - token["h"] * 0.3 and t is not token]
        for t in after:
            if compact(t["text"]) in {"$", "|", ":"}:
                continue
            # 너무 멀리 떨어진 토큰은 다른 칸이다
            if t["box"][0] - token["box"][2] > self.line_h * 12:
                return None
            return t
        return None

    def below(self, token):
        # 바로 아래 줄에서 가로로 겹치고 왼쪽에 라벨이 없는 숫자 토큰 (라벨 위·값 아래 배치)
        nxt = token["line"] + 1
        if nxt >= len(self.lines) or self.lines[nxt]["yc"] - token["yc"] > self.line_h * 2.0:
            return None
        for t in self.lines[nxt]["items"]:
            overlap = min(t["box"][2], token["box"][2]) - max(t["box"][0], token["box"][0])
            if overlap > 0 and to_number(t["text"]) is not None:
                left = [o for o in self.lines[nxt]["items"] if o["box"][2] <= t["box"][0] and HANGUL.search(o["text"])]
                return None if left else t
        return None

    def value_of(self, label_token):
        own = trailing_number(label_token["text"])
        if own is not None:
            return own
        right = self.right_of(label_token)
        if right is not None:
            # 오른쪽이 숫자가 아니면(날짜 7/10, "-", 다른 라벨) 값이 없는 것으로 본다 — 더 먼 칸으로 건너뛰지 않는다
            return to_number(right["text"])
        below = self.below(label_token)
        return to_number(below["text"]) if below is not None else None


def labeled_rows(layout, keywords, exclude=()):
    rows = []
    for t in layout.tokens:
        c = compact(t["text"])
        if not HANGUL.search(c) or not any(k in c for k in keywords) or any(e in c for e in exclude):
            continue
        rows.append({"label": t["text"], "value": layout.value_of(t), "_token": t})
    return rows


def order_tables(layout):
    # "매수가"/"매도가" 헤더마다 그 열 아래 행을 위에서부터 읽는다 — 방향은 헤더 글자로만
    headers = [t for t in layout.tokens if ("매수가" in compact(t["text"]) or "매도가" in compact(t["text"]))]
    tables = []
    for h in sorted(headers, key=lambda t: (t["yc"], t["box"][0])):
        pad = (h["box"][2] - h["box"][0]) * 0.6
        lo, hi = h["box"][0] - pad, h["box"][2] + pad
        rows, last_y = [], h["yc"]
        for line in layout.lines[h["line"] + 1:]:
            if line["yc"] - last_y > layout.line_h * 2.6 or len(rows) >= 12:
                break
            cell = next((t for t in line["items"] if lo <= t["xc"] <= hi), None)
            if cell is None:
                continue
            c = compact(cell["text"])
            # 다른 블록 헤더·라벨이 같은 열에 나오면 블록 끝
            if HANGUL.search(c) or "limit" in c.lower() or "vwap" in c.lower():
                break
            price = to_number(cell["text"])
            if price is None and not is_dash(cell["text"]):
                break
            qty_token = layout.right_of(cell)
            rows.append({"price": num_out(price), "qty": parse_qty(qty_token["text"]) if qty_token else None})
            last_y = line["yc"]
        tables.append({"header": h["text"], "rows": rows})
    return tables


def parse_qty(text):
    c = compact(text)
    if "전부" in c or c.upper() == "ALL":
        return "ALL"
    if is_dash(c):
        return None
    v = to_number(c)
    return num_out(v)


def first_value(rows, keyword):
    for r in rows:
        if keyword in compact(r["label"]) and r["value"] is not None:
            return r["value"]
    return None


def build_result(tokens):
    layout = Layout(tokens)
    # "N 배수 예시" 섹션 아래의 누적개수는 무시한다
    example_y = min((t["yc"] for t in layout.tokens if "배수" in compact(t["text"]) and "예시" in compact(t["text"])),
                    default=float("inf"))
    capital = labeled_rows(layout, ("현사이클시작", "잔금", "시작원금"), exclude=("차수",))
    # 날짜·분수 형태 "현사이클시작"은 값이 None이 되므로 금액 행만 남긴다
    capital = [r for r in capital if r["value"] is not None]
    performance = labeled_rows(layout, ("종가", "평단", "실현", "수익률", "수익"))
    quantity = [r for r in labeled_rows(layout, ("보유개수", "누적개수", "매수개수"))
                if r["_token"]["yc"] < example_y]

    season = first_value(capital, "시작원금")
    if season is None:
        for line in layout.lines:
            m = GUIDE_CAPITAL.search(" ".join(t["text"] for t in line["items"]))
            if m:
                season = float(m.group(1).replace(",", ""))
                break

    def strip(rows):
        return [{"label": r["label"], "value": num_out(r["value"])} for r in rows]

    return {
        "order_tables": order_tables(layout),
        "current_cycle_start": num_out(first_value(capital, "현사이클시작")),
        "season_start_capital": num_out(season),
        "capital_rows": strip(capital),
        "performance_rows": strip(performance),
        "current_cycle_realized_pnl": num_out(first_value(performance, "현사이클실현수익")),
        "avg_price": num_out(first_value(performance, "평단")),
        "holding_qty": num_out(first_value(quantity, "보유개수")),
        "cumulative_qty": num_out(first_value(quantity, "누적개수")),
        "buy_qty": num_out(first_value(quantity, "매수개수")),
    }


# ── 실행 ─────────────────────────────────────────────────────────

def peak_rss_mb():
    # ru_maxrss 단위: Linux KB, macOS 바이트
    rss = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    return round(rss / (1024 * 1024) if platform.system() == "Darwin" else rss / 1024, 1)


def main(argv=None):
    ap = argparse.ArgumentParser(description="PaddleOCR 재생 비교 — OcrReplayRunner paddle 조합의 응답을 만든다")
    ap.add_argument("--archive", required=True, type=Path, help="ocr-archive 사본 루트")
    ap.add_argument("--out", required=True, type=Path, help="OcrReplayRunner의 OCR_REPLAY_OUT과 같은 폴더")
    ap.add_argument("--device", default="cpu")
    ap.add_argument("--force", action="store_true", help="이미 만든 응답도 다시 판독")
    ap.add_argument("--reparse", action="store_true", help="판독은 다시 하지 않고 tokens.json으로 응답만 다시 만든다")
    args = ap.parse_args(argv)

    cases = load_cases(args.archive.expanduser())
    if not cases:
        print(f"보관 이미지가 있는 실행 폴더가 없음: {args.archive}", file=sys.stderr)
        return 1
    out = args.out.expanduser()
    engine, init_s = None, 0.0
    metrics = []
    for key, _run, images in cases:
        response = out / "responses" / key / f"paddle--{MODEL_TAG}.txt"
        tokens_file = out / "paddle" / key / "tokens.json"
        if args.reparse:
            if not tokens_file.exists():
                print(f"{key}: tokens.json 없음 — 건너뜀")
                continue
            tokens = json.loads(tokens_file.read_text(encoding="utf-8"))
            seconds = None
        else:
            if response.exists() and not args.force:
                print(f"{key}: 이미 있음 — 건너뜀(--force로 다시)")
                continue
            if engine is None:
                t0 = time.perf_counter()
                engine = PaddleEngine(args.device)
                init_s = round(time.perf_counter() - t0, 2)
            t0 = time.perf_counter()
            # 운영 보관은 사례당 이미지 1장이다. 여러 장이면 위에서부터 이어 붙인 것처럼 세로로 밀어 둔다
            tokens, offset = [], 0.0
            for img in images:
                part = engine.read(img)
                for t in part:
                    b = t["box"]
                    t["box"] = [b[0], b[1] + offset, b[2], b[3] + offset]
                tokens += part
                offset = max([offset] + [t["box"][3] for t in tokens]) + 100
            seconds = round(time.perf_counter() - t0, 2)
            tokens_file.parent.mkdir(parents=True, exist_ok=True)
            tokens_file.write_text(json.dumps(tokens, ensure_ascii=False, indent=1), encoding="utf-8")
        result = build_result(tokens)
        response.parent.mkdir(parents=True, exist_ok=True)
        response.write_text(json.dumps(result, ensure_ascii=False, indent=1), encoding="utf-8")
        metrics.append({"case": key, "seconds": seconds, "tokens": len(tokens)})
        print(f"{key}: 토큰 {len(tokens)}개" + (f", {seconds}s" if seconds is not None else ""))

    timed = [m["seconds"] for m in metrics if m["seconds"] is not None]
    summary = {
        "engine": engine_versions(),
        "platform": f"{platform.system()} {platform.machine()} / Python {platform.python_version()}",
        "model_init_seconds": init_s,
        "cases": metrics,
        "seconds_median": round(statistics.median(timed), 2) if timed else None,
        "seconds_max": max(timed) if timed else None,
        "peak_rss_mb": peak_rss_mb(),
    }
    if not args.reparse:
        (out / "paddle-metrics.json").write_text(json.dumps(summary, ensure_ascii=False, indent=1), encoding="utf-8")
    print(json.dumps({k: v for k, v in summary.items() if k != "cases"}, ensure_ascii=False))
    return 0


def engine_versions():
    try:
        import paddle
        import paddleocr
        return f"paddleocr {paddleocr.__version__}, paddlepaddle {paddle.__version__}, lang=korean (PP-OCRv5)"
    except Exception:
        return "unknown"


if __name__ == "__main__":
    sys.exit(main())
