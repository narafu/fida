# PaddleOCR 재생 비교

Gemini OCR을 로컬 OCR(PaddleOCR)로 바꿀 만한지 보관 이미지로 비교하는 도구다. 운영 코드와 배포 이미지에는 들어가지 않는다.

- `paddle_replay.py`: 보관 이미지를 PaddleOCR(한국어 PP-OCRv5)로 읽고, 글자 상자의 위치로 매수·매도 표와 라벨 행을 묶어 Gemini 응답과 같은 JSON을 만든다. 묶기는 비교용 최소 구현이다.
- `OcrReplayRunner`의 `paddle` 조합: 그 JSON을 운영과 같은 `GeminiResponseParser`·`OcrResultReconciler`로 채점한다. Gemini를 부르지 않는다.
- 결과 보고서에 두 숫자가 나온다.
  - **전 필드 일치**: 최종 주문·현사이클 시작·실현손익·평단·보유수량이 기준과 모두 같은 사례 수(Gemini와 같은 기준)
  - **숫자 판독**: 기준 값의 숫자가 PaddleOCR 판독 글자에 그대로 있는지. 묶기 실수와 글자 판독 실수를 나눠 보려는 값이다

## 준비 (한 번)

Python 3.9~3.13 (PaddlePaddle 3.3.1 휠 범위). macOS arm64·Linux x86_64 휠이 있다. Linux arm64(OCI) 휠은 PyPI에 3.2.2까지만 있다.

```bash
python3 -m venv ~/.venvs/fida-paddle
~/.venvs/fida-paddle/bin/pip install -r tools/ocr-replay-paddle/requirements.txt
```

첫 실행 때 모델을 내려받는다(`~/.paddlex/official_models`).

## 실행

`OUT`은 2026-12-13 재생 비교 때 쓴 결과 폴더다(`responses/`에 Gemini 응답 캐시, `expected/`에 이미지로 확인한 5건). 기본값은 저장소의 `build/ocr-replay`다.

```bash
ARCHIVE=~/fida-ocr-replay/ocr-archive   # 보관 이미지 사본
OUT=build/ocr-replay                    # 지난 재생 비교 결과 폴더

# 1) PaddleOCR 판독 → OUT/responses/<사례>/paddle--paddleocr.txt, OUT/paddle/, OUT/paddle-metrics.json
~/.venvs/fida-paddle/bin/python -I tools/ocr-replay-paddle/paddle_replay.py --archive "$ARCHIVE" --out "$OUT"

# 2) 채점 — GEMINI_API_KEY를 넣지 않는다. Gemini는 캐시만 읽고, 캐시가 없으면 NOT_RUN으로 남는다
OCR_REPLAY_DIR="$ARCHIVE" OCR_REPLAY_OUT="$OUT" \
OCR_REPLAY_COMBOS=current-high,paddle OCR_REPLAY_HIGH_MODEL=gemini-3.8-flash OCR_REPLAY_REFERENCE=current-high \
  bash gradlew test --tests "com.fida.adapter.out.ocr.OcrReplayRunner" --rerun -i
```

- 기준: `expected/` 파일이 있는 사례는 그 값, 나머지는 `current-high`(gemini-3.8-flash, 12-13 비교에서 21/21) 결과.
- 묶기 규칙만 고쳐 다시 채점할 때는 판독을 다시 하지 않는다: `paddle_replay.py ... --reparse` 뒤 2)만.
- 같은 21건으로 규칙을 고친 뒤의 점수는 낙관적이다. 첫 실행 점수와 따로 적는다.

## 결과 파일 (모두 git 금지)

- `report-public.md`: 값 없는 요약. `paddle` 열과 "PaddleOCR 숫자 판독" 표
- `report-detail.md`: 값이 들어간 사례별 비교
- `paddle/<사례>/tokens.json`: PaddleOCR 원시 판독(글자·신뢰도·상자)
- `paddle-metrics.json`: 사례별 판독 시간, 모델 로드 시간, 최대 메모리(RSS)

## 테스트

```bash
python3 -I tools/ocr-replay-paddle/test_paddle_replay.py   # PaddleOCR 없이 묶기 규칙만
```
