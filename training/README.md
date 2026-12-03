# Fine-tune the Arabic command model for free

This project fine-tunes the open Qwen2.5-0.5B-Instruct base model; it does not train a large language model from zero. The Colab run needs an available free GPU. Do not select paid hardware or enter billing details.

1. Open [the notebook in Google Colab](https://colab.research.google.com/github/momomomoc75x-arch/AutoRunner/blob/main/training/train_colab.ipynb).
2. Select **Runtime > Change runtime type > T4 GPU** if the free option is available.
3. Run the notebook cells in order. When prompted, use a Hugging Face token with write access to your personal repositories. Enter it only in Colab's secure prompt, never in chat.
4. The notebook trains a small LoRA customization, merges it into the base model, uploads the public model, and creates a free public CPU Space.
5. Free GPU availability and free Space uptime are not guaranteed. If Colab offers only paid hardware or the Space asks for billing, stop; no paid resources are required by these files.

The training examples in `commands.jsonl` can be edited to change the model's command vocabulary. The Space exposes a small `/api/chat` endpoint and rejects commands outside its allowlist.
