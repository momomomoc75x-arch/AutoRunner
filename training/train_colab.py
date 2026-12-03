import json
import os
from pathlib import Path

import torch
from huggingface_hub import HfApi, get_token
from peft import LoraConfig, get_peft_model
from torch.utils.data import Dataset
from transformers import (
    AutoModelForCausalLM,
    AutoTokenizer,
    Trainer,
    TrainingArguments,
)


BASE_MODEL = "Qwen/Qwen2.5-0.5B-Instruct"
MODEL_REPO = "autorunner-arabic-agent"
SYSTEM_PROMPT = """حوّل طلب المستخدم إلى أوامر Android قصيرة، أمر واحد في كل سطر، ومن دون شرح.
الأوامر المسموحة: open <package>, wait <seconds>, tap <x> <y>,
swipe <x1> <y1> <x2> <y2>, type <text>, click <visible text>, back, home,
recents, notifications, torch on, torch off, vibrate <milliseconds>, toast <text>.
لا تخمّن إحداثيات أو نصوص أزرار غير مذكورة. إذا كان الطلب غير واضح أخرج # مش فاهم."""


class CommandDataset(Dataset):
    def __init__(self, rows, tokenizer, max_length=384):
        self.samples = []
        for row in rows:
            prompt = tokenizer.apply_chat_template(
                [
                    {"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": row["instruction"]},
                ],
                tokenize=True,
                add_generation_prompt=True,
            )
            full = tokenizer.apply_chat_template(
                [
                    {"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": row["instruction"]},
                    {"role": "assistant", "content": row["output"]},
                ],
                tokenize=True,
                add_generation_prompt=False,
            )
            prefix = 0
            for left, right in zip(prompt, full):
                if left != right:
                    break
                prefix += 1
            if prefix == 0:
                raise ValueError("Could not find prompt prefix in chat template output")
            full = full[:max_length]
            labels = [-100] * min(prefix, len(full)) + full[prefix:]
            self.samples.append(
                {"input_ids": full, "attention_mask": [1] * len(full), "labels": labels}
            )

    def __len__(self):
        return len(self.samples)

    def __getitem__(self, index):
        return self.samples[index]


class PadCollator:
    def __init__(self, pad_id):
        self.pad_id = pad_id

    def __call__(self, items):
        width = max(len(item["input_ids"]) for item in items)
        input_ids, masks, labels = [], [], []
        for item in items:
            padding = width - len(item["input_ids"])
            input_ids.append(item["input_ids"] + [self.pad_id] * padding)
            masks.append(item["attention_mask"] + [0] * padding)
            labels.append(item["labels"] + [-100] * padding)
        return {
            "input_ids": torch.tensor(input_ids, dtype=torch.long),
            "attention_mask": torch.tensor(masks, dtype=torch.long),
            "labels": torch.tensor(labels, dtype=torch.long),
        }


def main():
    if not torch.cuda.is_available():
        raise SystemExit(
            "No free GPU is attached. In Colab choose Runtime > Change runtime type > T4 GPU, "
            "then rerun. Do not select any paid hardware."
        )

    data_path = Path(__file__).with_name("commands.jsonl")
    rows = [json.loads(line) for line in data_path.read_text(encoding="utf-8").splitlines()]
    if len(rows) < 20:
        raise ValueError("Training data is unexpectedly small")

    if not get_token():
        raise SystemExit("Run the notebook's Hugging Face login cell before training.")
    api = HfApi()
    username = api.whoami()["name"]
    repo_id = f"{username}/{MODEL_REPO}"
    api.create_repo(repo_id, repo_type="model", private=False, exist_ok=True)

    use_bf16 = torch.cuda.is_bf16_supported()
    dtype = torch.bfloat16 if use_bf16 else torch.float16
    tokenizer = AutoTokenizer.from_pretrained(BASE_MODEL)
    if tokenizer.pad_token_id is None:
        tokenizer.pad_token = tokenizer.eos_token
    tokenizer.padding_side = "right"

    model = AutoModelForCausalLM.from_pretrained(BASE_MODEL, torch_dtype=dtype)
    model.config.use_cache = False
    model.gradient_checkpointing_enable()
    model.enable_input_require_grads()
    model = get_peft_model(
        model,
        LoraConfig(
            r=8,
            lora_alpha=16,
            lora_dropout=0.05,
            target_modules=["q_proj", "k_proj", "v_proj", "o_proj"],
            task_type="CAUSAL_LM",
        ),
    )
    model.print_trainable_parameters()

    dataset = CommandDataset(rows, tokenizer)
    args = TrainingArguments(
        output_dir="/content/autorunner-training",
        num_train_epochs=8,
        per_device_train_batch_size=2,
        gradient_accumulation_steps=4,
        learning_rate=1e-4,
        warmup_ratio=0.05,
        logging_steps=5,
        save_strategy="no",
        report_to="none",
        fp16=not use_bf16,
        bf16=use_bf16,
        gradient_checkpointing=True,
        optim="adamw_torch",
        seed=42,
    )
    trainer = Trainer(
        model=model,
        args=args,
        train_dataset=dataset,
        data_collator=PadCollator(tokenizer.pad_token_id),
    )
    trainer.train()

    merged = trainer.model.merge_and_unload()
    merged.config.use_cache = True
    merged.save_pretrained("/content/autorunner-export", safe_serialization=True)
    tokenizer.save_pretrained("/content/autorunner-export")
    merged.push_to_hub(repo_id, safe_serialization=True)
    tokenizer.push_to_hub(repo_id)
    print(f"Model uploaded: https://huggingface.co/{repo_id}")


if __name__ == "__main__":
    main()
