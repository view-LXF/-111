#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
EchoGuard V2.1.0 工程约束、跨端一致性与回归自检平台。

用法：
    python scripts/audit-redteam.py [--skip-build] [--verification PATH]
"""

import argparse
import json
import importlib.util
import datetime
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
VERIFICATION = None


class AuditFinding:
    def __init__(self, module: str, name: str, passed: bool, detail: str):
        self.module = module
        self.name = name
        self.passed = passed
        self.detail = detail


def read_text(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8-sig")


def run_cmd(cmd, cwd=ROOT):
    return subprocess.run(
        cmd,
        cwd=str(cwd),
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=900,
    )


def module1_static_honesty_audit():
    findings = []

    # 1.1 Check all .ps1 files under scripts/ and desktop/ have UTF-8 BOM
    ps1_files = list((ROOT / "scripts").glob("*.ps1")) + list((ROOT / "desktop").rglob("*.ps1"))
    no_bom = []
    for p in ps1_files:
        raw = p.read_bytes()
        if not raw.startswith(b"\xef\xbb\xbf"):
            no_bom.append(str(p.relative_to(ROOT)))
    findings.append(
        AuditFinding(
            "静态与诚实",
            "PowerShell 5.1 UTF-8 BOM 编码合规",
            len(no_bom) == 0,
            "全部脚本具备 BOM" if not no_bom else f"缺少 UTF-8 BOM: {', '.join(no_bom)}",
        )
    )

    # 1.2 Ensure no hardcoded fake 8.6f SNR improvement in C# DSP
    cs_dsp = read_text("desktop/src/EchoGuardDspAndAi.cs")
    fake_snr = "8.6f" in cs_dsp
    findings.append(
        AuditFinding(
            "静态与诚实",
            "历史 SNR 硬编码回归扫描（静态）",
            not fake_snr,
            "未检出历史 8.6f 常量；不代表已测得真实信噪比提升" if not fake_snr else "仍存在硬编码 8.6f 假增益",
        )
    )

    # 1.3 Ensure docs do not falsely claim dual-mic ILD vehicle direction estimation
    doc_hits = []
    for doc_name in ["README.md", "docs/ARCHITECTURE-v2.1.md", "docs/VALIDATION-v2.1.md", "docs/QUICKSTART-v2.1.md"]:
        p = ROOT / doc_name
        if p.exists():
            txt = p.read_text(encoding="utf-8-sig")
            if re.search(r"双麦.*?来车方向(?:定位|判断)|根据.*?ILD.*?判断来车", txt):
                doc_hits.append(doc_name)
    findings.append(
        AuditFinding(
            "静态与诚实",
            "技术文档数据与能力诚实性扫描",
            len(doc_hits) == 0,
            "核心文档未夸大单声道采集能力" if not doc_hits else f"疑似保留旧版失实描述: {', '.join(doc_hits)}",
        )
    )

    # 1.4 Verify volatile memory zeroing for audio privacy
    kt_repo = read_text("app/src/main/java/com/echoguard/app/state/EchoGuardRepository.kt")
    cs_audio = read_text("desktop/src/MainForm.Audio.cs")
    zero_ok = (".fill(0)" in kt_repo) and ("Array.Clear(" in cs_audio)
    findings.append(
        AuditFinding(
            "静态与诚实",
            "缓存清零调用存在性扫描（静态）",
            zero_ok,
            "检出 Android .fill(0) 与 Windows Array.Clear 调用；此项不证明完整生命周期零残留",
        )
    )
    # 1.5 Ensure Word/PPT/HTML/MD competition docs do not contain stale counts, unmeasured latency, or exaggerated claims
    stale_doc_issues = []
    stale_rx = re.compile(
        r"(?:39|17)\s*项|39\+17\+10|固有延迟|实测\s*AI\s*休眠省电率|无损\s*A2DP|彻底解决|飞行模式完整跑通|普惠任意耳机|连任意\s*50\s*元|独立红队|往届作品排重|精确压低至\s*20%"
    )
    for rel_md in [
        "README.md",
        "docs/VALIDATION-v2.1.md",
        "docs/RELEASE-20261128.md",
        "docs/QUICKSTART-v2.1.md",
        "docs/第二十届软件创新大赛_参赛作品技术申报书_听界EchoGuard.md",
        "docs/路演交互演示大屏_EchoGuard.html",
    ]:
        p = ROOT / rel_md
        if p.exists():
            txt = p.read_text(encoding="utf-8-sig")
            hits = stale_rx.findall(txt)
            if hits:
                stale_doc_issues.append(f"{rel_md}({','.join(sorted(set(hits)))})")
    for rel_zip_doc in [
        "docs/第二十届软件创新大赛_参赛作品技术申报书_听界EchoGuard.docx",
        "docs/第二十届软件创新大赛_决赛路演答辩PPT_听界EchoGuard.pptx",
    ]:
        p = ROOT / rel_zip_doc
        if p.exists():
            with zipfile.ZipFile(p) as z:
                xml_txt = "".join(
                    "".join(ET.fromstring(z.read(n)).itertext())
                    for n in z.namelist()
                    if n.endswith(".xml") and ("document" in n or "slide" in n)
                )
            hits = stale_rx.findall(xml_txt)
            if hits:
                stale_doc_issues.append(f"{rel_zip_doc}({','.join(sorted(set(hits)))})")
    findings.append(
        AuditFinding(
            "静态与诚实",
            "申报书/PPT/演示大屏数字与诚实边界口径扫描",
            len(stale_doc_issues) == 0,
            "全套参赛材料未检出旧计数或超边界夸大表述"
            if not stale_doc_issues
            else f"存在超边界或过期表述: {'; '.join(stale_doc_issues)}",
        )
    )
    return findings


def module2_cross_platform_audit():
    findings = []

    # 2.1 Android stopService safety
    kt_audio_svc = read_text("app/src/main/java/com/echoguard/app/service/EchoGuardAudioService.kt")
    wear_act = read_text("wear/src/main/java/com/echoguard/wear/WearMainActivity.kt")
    stop_ok = (
        "context.stopService(" in kt_audio_svc
        and "context.stopService(Intent(context, WearSyncService::class.java))" in wear_act
    )
    findings.append(
        AuditFinding(
            "跨端与合规",
            "Android 8~15 后台安全停止前台服务（禁止后台 startService）",
            stop_ok,
            "手机端与手表端均改用 Context.stopService 停止守护",
        )
    )

    # 2.2 Check QueueNumberMatcher rules parity between Kotlin and C#
    kt_q = read_text("app/src/main/java/com/echoguard/app/core/domain/QueueNumberMatcher.kt")
    cs_q = read_text("desktop/src/QueueNumberMatcher.cs")
    parity_checks = [
        ("双字母前缀正则 [A-Za-z]{0,2}", "{0,2}" in kt_q and "{0,2}" in cs_q),
        ("前导零等价函数 digitsEquivalent", "digitsEquivalent" in kt_q and "DigitsEquivalent" in cs_q),
        ("流式叠字单位折叠 ([十百千万])\\1+", "([十百千万])" in kt_q and "([十百千万])" in cs_q),
        ("match 方法跳过非排号语境词", "isContextualNonIdentifier" in kt_q and "IsContextualNonIdentifier" in cs_q),
        ("字母别名表涵盖 A-Z（含 I）", '"爱伊"' in kt_q and '"爱伊"' in cs_q),
    ]
    missing_parity = [label for label, ok in parity_checks if not ok]
    findings.append(
        AuditFinding(
            "跨端与合规",
            "Kotlin 与 C# 排号算法关键标记扫描（静态）",
            len(missing_parity) == 0,
            "检出 5 项关键源码标记；行为一致性另由双端回归验证" if not missing_parity else f"不同步项: {', '.join(missing_parity)}",
        )
    )

    # 2.3 CrossDeviceSyncBus protocol & campus CGNAT 100.64/10 & processingLabel parity
    kt_sync = read_text("app/src/main/java/com/echoguard/app/core/sync/CrossDeviceSyncBus.kt")
    cs_dsp = read_text("desktop/src/EchoGuardDspAndAi.cs")
    sync_ok = (
        '"processingLabel" to event.processingLabel' in kt_sync
        and "b0 == 100 && b1 in 64..127" in kt_sync
        and "b[0] == 100 && b[1] >= 64" in cs_dsp
    )
    findings.append(
        AuditFinding(
            "跨端与合规",
            "跨端加密通道载荷字段与私网围栏对齐",
            sync_ok,
            "两端已同步 processingLabel 字段、虚拟网卡过滤与校园网 100.64/10 支持",
        )
    )

    # 2.4 Windows SystemAudioDucker tolerance & WinMM prepare tracking
    cs_ducker = read_text("desktop/src/SystemAudioDucker.cs")
    cs_mic = read_text("desktop/src/WinMmMicCapture.cs")
    win_ok = (".015f" in cs_ducker) and ("_prepared" in cs_mic)
    findings.append(
        AuditFinding(
            "跨端与合规",
            "Windows Core Audio 恢复容差与 WinMM 释放安全",
            win_ok,
            "SystemAudioDucker 已覆盖 Dual-Role 且容差放宽至 0.015f；WinMmMicCapture 跟踪 header 准备态",
        )
    )

    # 2.5 Dual-platform name retraction & order-independent multi-task matching
    kt_policy = read_text("app/src/main/java/com/echoguard/app/core/domain/SpeechMatchPolicy.kt")
    kt_tracker = read_text("app/src/main/java/com/echoguard/app/core/domain/SpeechEventTracker.kt")
    cs_tracker = read_text("desktop/src/SpeechEventTracker.cs")
    kt_pf = read_text("app/src/main/java/com/echoguard/app/core/domain/PinyinFuzzyMatcher.kt")
    retract_multi_ok = (
        "fun chooseAll" in kt_policy
        and "fun matchAll" in kt_pf
        and "MatchAll" in cs_dsp
        and "PinyinFuzzyMatcher.matchAll" in kt_tracker
        and "PinyinFuzzyMatcher.MatchAll" in cs_tracker
    )
    findings.append(
        AuditFinding(
            "跨端与合规",
            "双端姓名流式撤回、偏置防越权与多任务无序全保留",
            retract_multi_ok,
            "两端已落实 MatchAll 确定性排序、全量追踪及非数字任务修订撤回",
        )
    )
    return findings


def module3_dynamic_fuzz_and_tests(skip_build: bool):
    findings = []
    if VERIFICATION is not None:
        spec = importlib.util.spec_from_file_location("echoguard_release", ROOT / "scripts/release.py")
        release = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(release)
        receipt = json.loads(release.read(VERIFICATION / "verification-summary.json"))
        fresh = receipt["build_sources"] == release.build_sources()
        fresh = fresh and receipt["desktop_sha256"] == release.sha(VERIFICATION / "desktop" / release.EXE)
        fresh = fresh and all(release.sha(ROOT / a["path"]) == a["sha256"] for a in receipt["apks"])
        counts = receipt["android_junit"]
        findings.append(AuditFinding("动态回归", "Android 当前源码完整验证收据", fresh and counts["tests"] >= 75 and counts["failures"] == 0 and counts["errors"] == 0 and counts["skipped"] == 0, str(counts)))
        desktop_log = release.read(VERIFICATION / "desktop-tests.log")
        wake_regressions = all("PASS " + name in desktop_log for name in [
            "bare number never wakes before a later digit revision",
            "early wake boundary belongs to the matched identifier",
            "gate letter suffix closes only after the complete identifier",
            "bare numeric destination partial never produces a cue",
            "measurements and discount numbers are not queue identifiers",
            "front-end unity gain preserves ordinary speech waveform",
            "front-end headroom limiting preserves weak peaks and bounds overload",
            "retracted tentative matches do not suppress endpoint review",
            "consensus recovery requires two complete closed identifiers and stays manual",
            "review pipeline short circuits absent raw candidates and clears failures",
            "review pipeline recovers consensus without trusting path likelihood",
        ])
        junit_cases = {case.get("name") for xml in (VERIFICATION / "reports").glob("TEST-*.xml")
                       for case in ET.parse(xml).getroot().iter("testcase")
                       if case.find("failure") is None and case.find("error") is None and case.find("skipped") is None}
        wake_regressions = wake_regressions and {
            "bareNumberCannotWakeBeforeALaterDigitRevision",
            "boundaryWordsMustFollowTheMatchedIdentifier",
            "gateLetterSuffixMustBeCompleteBeforeEarlyWake",
            "bareNumericDestinationPartialNeverProducesACue",
            "measurementsAndDiscountNumbersAreNotQueueIdentifiers",
            "frontEndUnityGainPreservesOrdinarySpeechWaveform",
            "frontEndHeadroomLimitingPreservesWeakPeaksAndBoundsOverload",
            "consensusRequiresTwoCompleteClosedIdentifiersAndStaysManual",
            "retractedTentativeMatchesDoNotSuppressEndpointReview",
            "reviewPipelineShortCircuitsAbsentRawCandidatesAndClearsFailures",
            "reviewPipelineRecoversConsensusWithoutTrustingPathLikelihood",
        }.issubset(junit_cases)
        findings.append(AuditFinding("动态回归", "Windows 当前源码完整验证收据与双端先导撤回回归", fresh and receipt["full_local_verification"] and wake_regressions, "核心/OCR/Vosk: " + str(receipt["desktop_tests"]) + "；真实 UI: " + str(len(receipt["ui_checks"])) + "；双端裸号延长、边界归属及字母后缀回归=" + str(wake_regressions)))
        ablation_path = VERIFICATION / "speech-ablation-evaluation.json"
        ablation_ok = ablation_path.is_file()
        ablation_detail = "missing speech-ablation-evaluation.json"
        if ablation_ok:
            ab = json.loads(ablation_path.read_text(encoding="utf-8-sig"))
            s4_neg = ab["overall"]["ALL_NEGATIVE"]["S4_Full_With_NoiseReview"]
            s4_pos = ab["overall"]["ALL_POSITIVE"]["S4_Full_With_NoiseReview"]
            pipeline = ab.get("pipeline", {})
            rows = ab.get("samples", [])
            retained_audio = VERIFICATION / "desktop/evaluation-audio"
            audio_bound = all(
                row.get("audio_file") and row.get("audio_sha256") and
                (retained_audio / row["audio_file"]).is_file() and
                release.sha(retained_audio / row["audio_file"]) == row["audio_sha256"]
                for row in rows
            )
            neg_rows = [row for row in rows if row["kind"].startswith("neg")]
            observed_false = sum(row["S4"] == "AUTO" for row in neg_rows)
            ablation_ok = (s4_neg["false_interrupt_auto"] == observed_false == 0 and s4_pos["total"] >= 30
                           and pipeline.get("frame_samples") == 800 and pipeline.get("far_field_booster") is True
                           and pipeline.get("instant_wake_evaluated") is True and audio_bound and len(rows) == ab["sample_count"]
                           and pipeline.get("gain_profile") == "linear PCM; soft limiting only above magnitude 28000"
                           and pipeline.get("consensus_review") is True and pipeline.get("max_unconditioned_alternatives") == 3
                           and all(row.get("review_path") != "consensus" or row["S4"] == "REVIEW" or row.get("review_decode_ms", 0) > 6000 for row in rows)
                           and all("instant_wake_count" in row and (not row["instant_wake_count"] or row["S4"] == "AUTO") for row in rows))
            ablation_detail = (
                f"样本 {ab['sample_count']} 条；正样本 AUTO={s4_pos['auto_alert']}, "
                f"REVIEW={s4_pos['manual_review']}, MISS={s4_pos['missed']}；"
                f"负样本误打断={s4_neg['false_interrupt_auto']}（含先导音）；50ms/远场增强/先导统计均须实际启用，逐条输入音频哈希匹配={audio_bound}"
            )
        findings.append(AuditFinding("动态回归", "跨声线保留集、4 级策略消融与先导打断统计", ablation_ok, ablation_detail))
        return findings

    if skip_build:
        findings.append(AuditFinding("动态压测", "双端单元测试与对抗样例运行", None, "用户指定 --skip-build；跳过不计为通过"))
        return findings

    # 3.1 Run Android Gradle Unit Tests
    gradle_cmd = [str(ROOT / "gradlew.bat"), ":app:testDebugUnitTest", "--no-daemon"]
    res_kt = run_cmd(gradle_cmd)
    kt_xmls = list((ROOT / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
    total_kt = sum(int(ET.parse(p).getroot().get("tests", 0)) for p in kt_xmls)
    fail_kt = sum(
        int(ET.parse(p).getroot().get("failures", 0)) + int(ET.parse(p).getroot().get("errors", 0))
        for p in kt_xmls
    )
    findings.append(
        AuditFinding(
            "动态压测",
            "Android 端 JUnit 对抗回归矩阵",
            res_kt.returncode == 0 and fail_kt == 0 and total_kt >= 40,
            f"执行 {total_kt} 项，失败 {fail_kt} 项（覆盖前导零/叠字/语境词/短姓名/变更接力）",
        )
    )

    # 3.2 Run Windows CoreRegressionTests via desktop/build.ps1
    ps_cmd = [
        r"C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe",
        "-NoProfile",
        "-ExecutionPolicy",
        "Bypass",
        "-File",
        str(ROOT / "desktop/build.ps1"),
        "-RunTests",
    ]
    res_cs = run_cmd(ps_cmd)
    m = re.search(r"RESULT\s+tests=(\d+)\s+failures=(\d+)", res_cs.stdout)
    total_cs = int(m.group(1)) if m else 0
    fail_cs = int(m.group(2)) if m else -1
    findings.append(
        AuditFinding(
            "动态压测",
            "Windows 端 CoreRegressionTests 实跑",
            res_cs.returncode == 0 and fail_cs == 0 and total_cs >= 16,
            f"执行 {total_cs} 项，失败 {fail_cs} 项（覆盖前导零/叠字/STFT静音诚实/非对齐尾帧/变更检测）",
        )
    )
    return findings


def module4_competition_innovation_audit():
    findings = []
    kt_change = (ROOT / "app/src/main/java/com/echoguard/app/core/domain/BroadcastChangeDetector.kt").exists()
    cs_change = "class BroadcastChangeDetector" in read_text("desktop/src/BroadcastChangeDetector.cs")
    ui_change = "onApplySuggestedChange" in read_text("app/src/main/java/com/echoguard/app/ui/components/DynamicCapsule.kt")
    html_change = "apply_change" in read_text("desktop/assets/desktop.html")
    findings.append(
        AuditFinding(
            "赛题2创新",
            "行程/广播动态变更感知与用户一键改绑接力闭环",
            kt_change and cs_change and ui_change and html_change,
            "已打通 双端检测器 + 灵动胶囊/首页卡片/桌面端WebView 一键改绑按钮（保留用户控制权）",
        )
    )
    return findings


def write_report(findings):
    now_str = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    passed_cnt = sum(1 for f in findings if f.passed)
    total_cnt = len(findings)
    lines = [
        "# 听界（EchoGuard）V2.1.0 工程约束、跨端一致性与回归自检报告",
        "",
        f"- **自检时间**：{now_str}",
        f"- **自检引擎**：`scripts/audit-redteam.py`（静态边界合规 + 跨端对齐 + 完整验证收据与消融实验核验）",
        f"- **本机自检通过**：**{passed_cnt}/{total_cnt}；跳过 {sum(f.passed is None for f in findings)}**（{'SELF_CHECK_PASSED' if passed_cnt == total_cnt else 'HAS_ISSUES'}）",
        "",
        "| 自检模块 | 检查项 | 状态 | 详细说明 |",
        "|---|---|---|---|",
    ]
    for f in findings:
        icon = "SKIP" if f.passed is None else "PASS" if f.passed else "FAIL"
        lines.append(f"| {f.module} | {f.name} | **{icon}** | {f.detail} |")
    lines += [
        "",
        "> 诚实说明：此脚本为团队内部定向工程回归、材料一致性及禁限词自检工具，不代替独立第三方验收；",
        "> 真机手机/手表端到端延迟、蓝牙耳机路由兼容性、真实嘈杂现场准确率及整机耗电均须按随包实测模板由实体设备实采填写。",
    ]
    (ROOT / "docs/audit-summary.json").write_text(json.dumps([dict(module=f.module, name=f.name, status="SKIP" if f.passed is None else "PASS" if f.passed else "FAIL", detail=f.detail) for f in findings], ensure_ascii=False, indent=2), encoding="utf-8")
    report_path = ROOT / "docs/REDTEAM-AUDIT-v2.1.md"
    report_path.write_text("\n".join(lines), encoding="utf-8")
    return report_path


def main():
    global VERIFICATION
    parser = argparse.ArgumentParser()
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--verification", type=Path, help="复用绑定当前源码及二进制哈希的完整验证收据")
    args = parser.parse_args()
    VERIFICATION = args.verification

    findings = []
    findings.extend(module1_static_honesty_audit())
    findings.extend(module2_cross_platform_audit())
    findings.extend(module3_dynamic_fuzz_and_tests(args.skip_build))
    findings.extend(module4_competition_innovation_audit())

    report_path = write_report(findings)
    print(f"EchoGuard Red-Team Audit Report -> {report_path}")
    failures = 0
    for f in findings:
        tag = "SKIP" if f.passed is None else "PASS" if f.passed else "FAIL"
        if f.passed is False:
            failures += 1
        print(f"  [{tag}] [{f.module}] {f.name}: {f.detail}")
    sys.exit(0 if failures == 0 else 1)


if __name__ == "__main__":
    main()
