import os
import re
import threading

import torch
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel
from transformers import AutoModelForCausalLM, AutoTokenizer


MODEL_ID = os.environ.get(
    "MODEL_ID", "Hamo-dev-20265/autorunner-arabic-agent"
)
SYSTEM_PROMPT = """حوّل طلب المستخدم إلى أوامر Android قصيرة، أمر واحد في كل سطر، ومن دون شرح.
الأوامر المسموحة: open <package>, wait <seconds>, tap <x> <y>,
swipe <x1> <y1> <x2> <y2>, type <text>, click <visible text>, back, home,
recents, notifications, torch on, torch off, vibrate <milliseconds>, toast <text>.
لا تخمّن إحداثيات أو نصوص أزرار غير مذكورة. لا تنفذ إرسال رسائل أو شراء أو دفع أو حذف.
إذا كان الطلب يتضمن إجراءً حساسًا أو غير واضح أخرج # محتاج مراجعة يدوية."""
ALLOWED = {
    "open", "wait", "tap", "swipe", "type", "click", "back", "home",
    "recents", "notifications", "torch", "vibrate", "toast",
}

app = FastAPI()
model = None
tokenizer = None
generation_lock = threading.Lock()


class ChatRequest(BaseModel):
    messages: list[dict]
    stream: bool = False


@app.on_event("startup")
def load_model():
    global model, tokenizer
    tokenizer = AutoTokenizer.from_pretrained(MODEL_ID)
    model = AutoModelForCausalLM.from_pretrained(
        MODEL_ID, torch_dtype=torch.float32, low_cpu_mem_usage=True
    )
    model.eval()


def valid_command(line):
    parts = line.split(maxsplit=1)
    if not parts or parts[0].lower() not in ALLOWED:
        return False
    command = parts[0].lower()
    arg = parts[1].strip() if len(parts) == 2 else ""
    if command in {"back", "home", "recents", "notifications"}:
        return not arg
    if command == "open":
        return bool(re.fullmatch(r"[A-Za-z0-9_.]+", arg))
    if command == "wait":
        try:
            return 0 < float(arg) <= 60
        except ValueError:
            return False
    if command in {"tap", "swipe"}:
        try:
            numbers = [float(value) for value in arg.split()]
            expected = 2 if command == "tap" else 4
            return len(numbers) == expected and all(0 <= n <= 10000 for n in numbers)
        except ValueError:
            return False
    if command == "torch":
        return arg.lower() in {"on", "off"}
    if command == "vibrate":
        try:
            return 0 < int(arg) <= 5000
        except ValueError:
            return False
    return bool(arg) and len(arg) <= 300 and "\n" not in arg


@app.get("/health")
def health():
    return {"ok": model is not None}


@app.post("/api/chat")
def chat(request: ChatRequest):
    if model is None or tokenizer is None:
        raise HTTPException(status_code=503, detail="Model is still loading")
    user_text = next(
        (str(item.get("content", "")) for item in reversed(request.messages)
         if item.get("role") == "user"),
        "",
    ).strip()
    if not user_text or len(user_text) > 1000:
        raise HTTPException(status_code=400, detail="Expected a short user command")

    prompt = tokenizer.apply_chat_template(
        [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": user_text},
        ],
        tokenize=False,
        add_generation_prompt=True,
    )
    inputs = tokenizer(prompt, return_tensors="pt")
    with generation_lock, torch.inference_mode():
        output = model.generate(
            **inputs,
            max_new_tokens=128,
            do_sample=False,
            pad_token_id=tokenizer.eos_token_id,
        )
    generated = tokenizer.decode(
        output[0][inputs["input_ids"].shape[1]:], skip_special_tokens=True
    )
    lines = [line.strip().strip("`") for line in generated.splitlines()]
    commands = [line for line in lines if valid_command(line)]
    content = "\n".join(commands) if commands else "# مش فاهم الطلب"
    return {"message": {"role": "assistant", "content": content}}
