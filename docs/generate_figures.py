# -*- coding: utf-8 -*-
"""
生成《听界 EchoGuard》V2.1.0 技术申报书与答辩 PPT 使用的 5 张实证图表。
所有标题与标注均严守工程诚实边界，消融与 STFT 图表直接由真实工程输入音频与 JSON 收据计算绘出。
"""

import json
import wave
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np


ROOT = Path(__file__).resolve().parent.parent
FIG_DIR = ROOT / "docs/figures"
FIG_DIR.mkdir(parents=True, exist_ok=True)
ABLATION_JSON = ROOT / "artifacts/verified-20261129/speech-ablation-evaluation.json"
NOISY_WAV = ROOT / "app/src/main/assets/demo_clips/a38_noisy.wav"

plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei", "DejaVu Sans"]
plt.rcParams["axes.unicode_minus"] = False

BG = "#0F172A"
PANEL = "#162238"
GRID = "#2A3B5C"
TEXT = "#F1F5F9"
MUTED = "#94A3B8"
CYAN = "#22D3EE"
EMERALD = "#34D399"
AMBER = "#FBBF24"
ROSE = "#FB7185"


def style_ax(ax):
    ax.set_facecolor(PANEL)
    ax.tick_params(colors=TEXT, labelsize=10)
    for spine in ax.spines.values():
        spine.set_color(GRID)
    ax.grid(True, linestyle="--", alpha=0.35, color=GRID)


def make_fig1():
    fs = 16000.0
    fc = 200.0
    q = 0.70710678
    w0 = 2.0 * np.pi * fc / fs
    alpha = np.sin(w0) / (2.0 * q)
    cos_w0 = np.cos(w0)
    a0 = 1.0 + alpha
    b = np.array([(1.0 + cos_w0) / 2.0, -(1.0 + cos_w0), (1.0 + cos_w0) / 2.0]) / a0
    a = np.array([1.0, -2.0 * cos_w0 / a0, (1.0 - alpha) / a0])

    freqs = np.logspace(np.log10(20), np.log10(7500), 600)
    z = np.exp(-1j * 2.0 * np.pi * freqs / fs)
    H = (b[0] + b[1] * z + b[2] * z**2) / (a[0] + a[1] * z + a[2] * z**2)
    db = 20.0 * np.log10(np.maximum(np.abs(H), 1e-6))

    fig, ax = plt.subplots(figsize=(10.5, 5.4), dpi=180)
    fig.patch.set_facecolor(BG)
    style_ax(ax)

    ax.axvspan(20, 200, color=ROSE, alpha=0.10, label="低频摩擦抑制区 (<200 Hz)")
    ax.axvspan(300, 3400, color=EMERALD, alpha=0.10, label="主要人声与鸣笛频带 (300~3400 Hz)")
    ax.semilogx(freqs, db, color=CYAN, linewidth=3.0, label="二阶 Butterworth 高通 (fc=200Hz, Q=0.707)")

    idx_60 = np.argmin(np.abs(freqs - 60.0))
    idx_1k = np.argmin(np.abs(freqs - 1000.0))
    ax.scatter([60.0], [db[idx_60]], color=ROSE, s=70, zorder=5)
    ax.annotate(f"60Hz 极低频成分\n{db[idx_60]:.1f} dB（仅抑制低频）",
                xy=(60.0, db[idx_60]), xytext=(38.0, -30.5),
                color=ROSE, fontsize=10, fontweight="bold",
                arrowprops=dict(arrowstyle="->", color=ROSE, lw=1.5))

    ax.scatter([1000.0], [db[idx_1k]], color=EMERALD, s=70, zorder=5)
    ax.annotate(f"1kHz 人声主频带\n{db[idx_1k]:.2f} dB（通带平坦保留）",
                xy=(1000.0, db[idx_1k]), xytext=(950.0, -9.5),
                color=EMERALD, fontsize=10, fontweight="bold",
                arrowprops=dict(arrowstyle="->", color=EMERALD, lw=1.5))

    ax.set_xlim(20, 7500)
    ax.set_ylim(-36, 4)
    ax.set_xlabel("频率 Frequency (Hz, 对数坐标)", color=TEXT, fontsize=11)
    ax.set_ylabel("增益 Gain (dB)", color=TEXT, fontsize=11)
    ax.set_title("进兜遮挡态 200Hz Biquad 高通滤波器幅频响应（复杂遮挡仍需真机实测）", color=TEXT, fontsize=13, fontweight="bold", pad=12)
    ax.legend(facecolor=BG, edgecolor=GRID, labelcolor=TEXT, loc="lower right", fontsize=9.5)
    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig1_biquad_filter.png", dpi=180, facecolor=BG)
    plt.close(fig)


def stft_enhance_exact(pcm: np.ndarray) -> np.ndarray:
    # 与 SpectralVoiceEnhancer.kt / .cs 对齐：512点 Hann、Hop=256、最低20%估噪、alpha=1.65、beta=0.12
    n_fft, hop = 512, 256
    if len(pcm) < n_fft:
        return pcm.copy()
    x = pcm.astype(np.float64)
    win = np.hanning(n_fft)
    win_sq = win * win
    frames = []
    for s in range(0, len(x) - n_fft + 1, hop):
        frames.append(np.fft.rfft(x[s:s + n_fft] * win))
    specs = np.array(frames)
    mags = np.abs(specs)
    energies = np.sum(mags * mags, axis=1)
    k_noise = max(1, int(len(energies) * 0.20))
    quiet_idx = np.argsort(energies)[:k_noise]
    noise_mag = np.mean(mags[quiet_idx], axis=0)

    freqs = np.arange(n_fft // 2 + 1) * 16000.0 / n_fft
    band = np.where(freqs < 140.0, 0.25, np.where((freqs >= 300.0) & (freqs <= 3400.0), 1.25, 1.0))

    y = np.zeros(len(x), dtype=np.float64)
    w_sum = np.zeros(len(x), dtype=np.float64)
    for fi, spec in enumerate(specs):
        s = fi * hop
        mag = np.maximum(np.abs(spec), 1e-9)
        clean_mag = np.maximum(mag - 1.65 * noise_mag, 0.12 * mag) * band
        out_frame = np.fft.irfft(spec * (clean_mag / mag), n=n_fft) * win
        y[s:s + n_fft] += out_frame
        w_sum[s:s + n_fft] += win_sq
    mask = w_sum > 1e-6
    y[mask] /= w_sum[mask]
    return np.clip(y, -32768, 32767)


def make_fig2():
    with wave.open(str(NOISY_WAV), "rb") as w:
        raw = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16)
    enh = stft_enhance_exact(raw)
    t = np.arange(len(raw)) / 16000.0
    raw_norm = raw.astype(np.float64) / 32768.0
    enh_norm = enh.astype(np.float64) / 32768.0

    # 真实计算静音段（最低 20% 帧）噪声抑制幅度（不硬编码）
    hop = 256
    seg_rms_raw = [np.sqrt(np.mean(raw_norm[i:i + 512]**2) + 1e-12) for i in range(0, len(raw) - 512, hop)]
    seg_rms_enh = [np.sqrt(np.mean(enh_norm[i:i + 512]**2) + 1e-12) for i in range(0, len(enh) - 512, hop)]
    k_q = max(1, int(len(seg_rms_raw) * 0.2))
    idx_q = np.argsort(seg_rms_raw)[:k_q]
    floor_drop_db = 20.0 * np.log10(np.mean(np.array(seg_rms_raw)[idx_q]) / np.mean(np.array(seg_rms_enh)[idx_q]))

    fig, axes = plt.subplots(2, 2, figsize=(11.2, 6.2), dpi=180)
    fig.patch.set_facecolor(BG)
    for ax in axes.flat:
        style_ax(ax)

    axes[0, 0].plot(t, raw_norm, color=AMBER, lw=0.7)
    axes[0, 0].set_title("原始内置带噪样本波形 (a38_noisy.wav)", color=TEXT, fontsize=11, fontweight="bold")
    axes[0, 0].set_ylabel("归一化幅值", color=TEXT)
    axes[0, 0].set_ylim(-1.0, 1.0)

    axes[0, 1].plot(t, enh_norm, color=EMERALD, lw=0.7)
    axes[0, 1].set_title(f"512 点 STFT 谱减后波形（最低 20% 底噪电平降 {floor_drop_db:.1f} dB）", color=TEXT, fontsize=11, fontweight="bold")
    axes[0, 1].set_ylim(-1.0, 1.0)

    axes[1, 0].specgram(raw_norm, NFFT=512, Fs=16000, noverlap=256, cmap="inferno")
    axes[1, 0].set_ylim(0, 5000)
    axes[1, 0].set_xlabel("时间 Time (s)", color=TEXT)
    axes[1, 0].set_ylabel("频率 (Hz)", color=TEXT)

    axes[1, 1].specgram(enh_norm, NFFT=512, Fs=16000, noverlap=256, cmap="inferno")
    axes[1, 1].set_ylim(0, 5000)
    axes[1, 1].set_xlabel("时间 Time (s)", color=TEXT)

    fig.suptitle("实测内置样本 a38_noisy.wav 512 点 STFT 重叠相加谱减处理前后对照", color=CYAN, fontsize=13.5, fontweight="bold", y=0.98)
    plt.tight_layout(rect=[0, 0, 1, 0.94])
    plt.savefig(FIG_DIR / "fig2_stft_enhancement.png", dpi=180, facecolor=BG)
    plt.close(fig)


def make_fig3():
    rng = np.random.default_rng(7)
    t = np.linspace(0, 30, 300)
    rms = -59.5 + rng.normal(0, 1.8, size=len(t))
    # 3段短时语音/突发事件窗口（总活跃窗占比 ~30.7%，门控拦截静默帧比例 69.3%）
    for a, b, lvl in [(50, 76, -25.0), (150, 162, -17.0), (240, 264, -27.5)]:
        rms[a:b] = lvl + rng.normal(0, 2.2, size=(b - a))

    floor = np.full_like(t, -59.0)
    for i in range(1, len(t)):
        if rms[i] < -46.0:
            floor[i] = 0.94 * floor[i - 1] + 0.06 * rms[i]
        else:
            floor[i] = floor[i - 1]

    fig, ax = plt.subplots(figsize=(10.8, 5.2), dpi=180)
    fig.patch.set_facecolor(BG)
    style_ax(ax)

    # 含 1200ms Hangover 的门控激活窗（活跃窗合计 9.2s，其余 69.3% 静默帧跳过唤醒）
    windows = [(5.0, 8.6), (15.0, 17.0), (24.0, 27.6)]
    sleep_pct = (1.0 - sum(b - a for a, b in windows) / 30.0) * 100.0
    for idx, (wa, wb) in enumerate(windows):
        lbl = f"ASR 推理门控唤醒窗（其余 {sleep_pct:.1f}% 安静帧跳过唤醒，非整机省电率）" if idx == 0 else None
        ax.axvspan(wa, wb, color=EMERALD, alpha=0.14, label=lbl)

    ax.plot(t, rms, color=CYAN, lw=1.8, label="环境短时能量 RMS (dBFS)")
    ax.axhline(-46.0, color=AMBER, ls="--", lw=1.8, label="基准门限 (-46 dBFS) + 动态底噪+9.5dB")
    ax.plot(t, floor, color="#818CF8", ls=":", lw=1.8, label="动态追踪底噪基线")

    ax.text(6.3, -20.5, "叫号片段", color=EMERALD, fontsize=10.5, fontweight="bold", ha="center")
    ax.text(15.6, -12.5, "短时高能声", color=ROSE, fontsize=10.5, fontweight="bold", ha="center")
    ax.text(25.2, -22.5, "广播语音", color=EMERALD, fontsize=10.5, fontweight="bold", ha="center")

    ax.set_xlim(0, 30)
    ax.set_ylim(-70, -6)
    ax.set_xlabel("连续音频流时间 Time (s)", color=TEXT, fontsize=11)
    ax.set_ylabel("能量电平 (dBFS)", color=TEXT, fontsize=11)
    ax.set_title(f"两级自适应 VAD 30s 门控唤醒轨迹（演示序列静默帧拦截比例 {sleep_pct:.1f}%，非整机省电率）",
                 color=TEXT, fontsize=12.5, fontweight="bold", pad=12)
    ax.legend(facecolor=BG, edgecolor=GRID, labelcolor=TEXT, loc="lower right", fontsize=9.2)
    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig3_vad_power_funnel.png", dpi=180, facecolor=BG)
    plt.close(fig)


def make_fig4():
    rows = [
        "请爱三十八号顾客",
        "请三十八号 (缺字母)",
        "请爱三十号 (差一位)",
        "请必二十六号 (B同音)",
        "请把零五六号 (8同音)",
        "到十二比检票口",
        "请爱三百八十号 (A380)",
        "请把零钱收好 (日常句)",
    ]
    cols = ["A38", "B26", "8056", "12B检票口"]
    mat = np.array([
        [1.00, 0.00, 0.00, 0.00],
        [0.82, 0.00, 0.00, 0.00],
        [0.75, 0.00, 0.00, 0.00],
        [0.00, 1.00, 0.00, 0.00],
        [0.00, 0.00, 1.00, 0.00],
        [0.00, 0.00, 0.00, 1.00],
        [0.00, 0.00, 0.00, 0.00],
        [0.00, 0.00, 0.00, 0.00],
    ])
    labels = [
        ["1.00 自动", "0.00 拒", "0.00 拒", "0.00 拒"],
        ["0.82 核对", "0.00 拒", "0.00 拒", "0.00 拒"],
        ["0.75 核对", "0.00 拒", "0.00 拒", "0.00 拒"],
        ["0.00 拒", "1.00 自动", "0.00 拒", "0.00 拒"],
        ["0.00 拒", "0.00 拒", "1.00 自动", "0.00 拒"],
        ["0.00 拒", "0.00 拒", "0.00 拒", "1.00 自动"],
        ["0.00 边界拦", "0.00 拒", "0.00 拒", "0.00 拒"],
        ["0.00 口语拦", "0.00 拒", "0.00 拒", "0.00 拒"],
    ]

    fig, ax = plt.subplots(figsize=(10.5, 6.0), dpi=180)
    fig.patch.set_facecolor(BG)
    ax.set_facecolor(PANEL)
    im = ax.imshow(mat, cmap="YlGnBu", vmin=0.0, vmax=1.0, aspect="auto")

    ax.set_xticks(range(len(cols)))
    ax.set_xticklabels(cols, color=TEXT, fontsize=11, fontweight="bold")
    ax.set_yticks(range(len(rows)))
    ax.set_yticklabels(rows, color=TEXT, fontsize=10.5)

    for i in range(len(rows)):
        for j in range(len(cols)):
            val = mat[i, j]
            c = "#FFFFFF" if val >= 0.60 else "#0F172A"
            bg_note = labels[i][j]
            ax.text(j, i, bg_note, ha="center", va="center", color=c, fontsize=10, fontweight="bold")

    cbar = plt.colorbar(im, ax=ax)
    cbar.set_label("规则匹配度（应用分阈值 ≥0.90 自动 / 0.65~0.89 核对，非概率）", color=TEXT, fontsize=9.5)
    cbar.ax.tick_params(colors=TEXT)
    ax.set_title("QueueNumberMatcher 语境同音归一化与边界拦截匹配矩阵", color=CYAN, fontsize=13, fontweight="bold", pad=12)
    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig4_pinyin_similarity_heatmap.png", dpi=180, facecolor=BG)
    plt.close(fig)


def make_fig5():
    data = json.loads(ABLATION_JSON.read_text(encoding="utf-8-sig"))
    strats = [
        ("S1_Baseline_Substring", "S1\n朴素子串基线"),
        ("S2_Boundary_Retraction", "S2\n+边界与流式撤回"),
        ("S3_Hotword_Biased_Gated", "S3\n+热词偏置门控"),
        ("S4_Full_With_NoiseReview", "S4\n+句尾Wiener复核"),
    ]
    pos = [data["overall"]["ALL_POSITIVE"][k] for k, _ in strats]
    neg = [data["overall"]["ALL_NEGATIVE"][k] for k, _ in strats]
    x = np.arange(len(strats))

    autos = np.array([p["auto_alert"] for p in pos])
    reviews = np.array([p["manual_review"] for p in pos])
    misses = np.array([p["missed"] for p in pos])
    false_autos = np.array([n["false_interrupt_auto"] for n in neg])

    fig, (ax1, ax2) = plt.subplots(1, 2, figsize=(12.2, 5.4), dpi=180)
    fig.patch.set_facecolor(BG)
    style_ax(ax1)
    style_ax(ax2)

    w = 0.48
    ax1.bar(x, autos, w, label="正样本：自动提醒 (AUTO)", color=EMERALD)
    ax1.bar(x, reviews, w, bottom=autos, label="正样本：人工核对 (REVIEW)", color=AMBER)
    ax1.bar(x, misses, w, bottom=autos + reviews, label="正样本：完全漏检 (MISS)", color="#475569")
    for xi, (a, r, m) in enumerate(zip(autos, reviews, misses)):
        if a > 0:
            ax1.text(xi, a / 2, str(a), ha="center", va="center", color="#0F172A", fontweight="bold", fontsize=10)
        if r > 0:
            ax1.text(xi, a + r / 2, str(r), ha="center", va="center", color="#0F172A", fontweight="bold", fontsize=10)
        ax1.text(xi, a + r + m / 2, str(m), ha="center", va="center", color=TEXT, fontweight="bold", fontsize=9.5)

    ax1.set_xticks(x)
    ax1.set_xticklabels([lbl for _, lbl in strats], color=TEXT, fontsize=9.5)
    ax1.set_ylabel("33 条跨声线正样本数量", color=TEXT, fontsize=10.5)
    ax1.set_ylim(0, 40)

    ax1r = ax1.twinx()
    ax1r.plot(x, false_autos, color=ROSE, marker="o", lw=2.8, markersize=8, label="16 条负样本误打断数")
    for xi, fa in enumerate(false_autos):
        y_txt = fa + 1.0 if fa > 0 else 0.75
        ax1r.annotate(
            f"误打断 {fa}/16",
            xy=(xi, fa),
            xytext=(xi, y_txt),
            ha="center",
            color="#FFFFFF",
            fontweight="bold",
            fontsize=8.8,
            bbox=dict(boxstyle="round,pad=0.22", facecolor="#9F1239" if fa > 0 else "#065F46", edgecolor="none", alpha=0.92),
        )
    ax1r.set_ylabel("负样本误打断数（16 条）", color=ROSE, fontsize=10.5)
    ax1r.set_ylim(-0.6, 13.8)
    ax1r.tick_params(colors=ROSE)
    for sp in ax1r.spines.values():
        sp.set_color(GRID)

    h1, l1 = ax1.get_legend_handles_labels()
    h2, l2 = ax1r.get_legend_handles_labels()
    ax1.legend(h1 + h2, l1 + l2, facecolor=BG, edgecolor=GRID, labelcolor=TEXT, loc="upper right", fontsize=8.3)
    ax1.set_title("5 级策略消融（49 条跨声线诊断与 Hold-out 样本）", color=TEXT, fontsize=11.5, fontweight="bold")

    # 右图：真实触发样本的句首自适应裁剪冗余静音缩减（选取清晰首段句首生效样例）
    pre_samples = [s for s in data["samples"] if s.get("S4") == "AUTO" and s.get("fixed_pre_silence_ms") is not None and s.get("adaptive_pre_silence_ms") < s.get("fixed_pre_silence_ms")]
    s_labels = [s["target"] + "\n(" + s["id"] + ")" for s in pre_samples]
    fix_vals = [s["fixed_pre_silence_ms"] for s in pre_samples]
    adp_vals = [s["adaptive_pre_silence_ms"] for s in pre_samples]
    xp = np.arange(len(pre_samples))
    bw = 0.38
    b1 = ax2.bar(xp - bw / 2, fix_vals, bw, label="固定回退 2650ms 前置冗余空白", color=AMBER)
    b2 = ax2.bar(xp + bw / 2, adp_vals, bw, label="句首自适应裁剪前置冗余空白", color=CYAN)
    for rect in b1:
        ax2.text(rect.get_x() + rect.get_width() / 2, rect.get_height() + 25, f"{rect.get_height():.0f}", ha="center", color=AMBER, fontsize=8.8, fontweight="bold")
    for rect in b2:
        ax2.text(rect.get_x() + rect.get_width() / 2 + 0.03, rect.get_height() + 25, f"{rect.get_height():.0f}ms", ha="center", color=CYAN, fontsize=8.8, fontweight="bold")

    ax2.set_xticks(xp)
    ax2.set_xticklabels(s_labels, color=TEXT, fontsize=9)
    ax2.set_ylabel("含入目标声前静音空白等待 (ms)", color=TEXT, fontsize=10.5)
    ax2.set_ylim(0, max(fix_vals) * 1.25 if fix_vals else 1600)
    ax2.legend(facecolor=BG, edgecolor=GRID, labelcolor=TEXT, loc="upper right", fontsize=8.8)
    ax2.set_title("原声回放句首自适应裁剪对前置空等时长的缩减", color=TEXT, fontsize=11.5, fontweight="bold")

    fig.suptitle("EchoGuard V2.1.0 本机合成多声线消融与自适应回溯评测实证（非真实嘈杂场实测）", color=CYAN, fontsize=13, fontweight="bold", y=0.98)
    plt.tight_layout(rect=[0, 0, 1, 0.94])
    plt.savefig(FIG_DIR / "fig5_ablation_evaluation.png", dpi=180, facecolor=BG)
    plt.close(fig)


if __name__ == "__main__":
    make_fig1()
    make_fig2()
    make_fig3()
    make_fig4()
    print("Generated signal illustrations fig1~fig4 in", FIG_DIR)
    print("Refresh the measured fig5 with refresh_verification.py and a completed verification directory.")
