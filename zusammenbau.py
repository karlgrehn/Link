"""Baut die F16-Datei des Coach-Modells: zusammenbau.py <gemma-3-1b-it-f16.gguf> <zusatz.safetensors> <ziel.gguf>
Grundmodell: registry.ollama.ai, gemma3:1b-it-fp16, sha256 fd3984f0…. Danach: llama-quantize ziel.gguf vici-coach-1.gguf Q5_K_M 4"""
import hashlib, shutil, sys
import numpy as np
from gguf import GGUFReader
from safetensors.numpy import load_file
N = {'attn_q': 'self_attn.q_proj', 'attn_k': 'self_attn.k_proj', 'attn_v': 'self_attn.v_proj', 'attn_output': 'self_attn.o_proj', 'ffn_gate': 'mlp.gate_proj', 'ffn_up': 'mlp.up_proj', 'ffn_down': 'mlp.down_proj'}
grund, zusatz, ziel = sys.argv[1:4]
shutil.copy(grund, ziel); z = load_file(zusatz); n = 0
r = GGUFReader(ziel, 'r+')
for t in r.tensors:
    p = t.name.split('.')
    if p[0] != 'blk' or p[2] not in N: continue
    k = f'layers.{p[1]}.{N[p[2]]}.lora_'; d = z[k + 'B'].astype(np.float64) @ z[k + 'A'].astype(np.float64)
    w = t.data.reshape(d.shape); w[...] = (w.astype(np.float64) + d).astype(np.float16); n += 1
r.data.flush(); assert 2 * n == len(z), n
print(n, hashlib.sha256(open(ziel, 'rb').read()).hexdigest())
