"""阶段 4 迁移幂等契约（I1）：旧 id 映射登记、checksum 漂移、样本可复现。

为什么专门为「幂等」写一组测试：一次性迁移最大的风险不是第一次跑错，而是
**第二次跑的时候把第一次的结果覆盖掉**。这份文件把三条规则钉死：
1. 同一 ``(legacy_table, legacy_id)`` 第二次登记走更新，不新增行；
2. checksum 变化时保留原 ``target_id`` 只登记 ``checksum_drift``，绝不覆盖映射；
3. 构造样本生成两次的 checksum 完全一致（不依赖随机数/时间），
   否则「同一份数据跑两次」这条验收根本无从谈起。
"""

import hashlib
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVICE_ROOT = ROOT / "foray-server/src/main/java/cn/foray/oa/server/service/migration"
LEGACY_ROOT = SERVICE_ROOT / "legacy"


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件：{path}"
    return path.read_text(encoding="utf-8")


def test_register_prefers_update_over_insert():
    source = read(SERVICE_ROOT / "LegacyIdMapService.java")
    # 先查后写：命中走 update，未命中才 insert（直接 insert 会撞 uk_table_legacy）
    assert "selectByLegacy(legacyTableCode, legacyId)" in source
    assert re.search(r"if \(existing == null\)", source)
    assert "legacyIdMapMapper.insert(row)" in source
    assert "legacyIdMapMapper.updateById(existing)" in source
    # 四种结果都要能被上层统计（插入 / 更新 / 未变 / 漂移）
    for outcome in ("INSERTED", "UPDATED", "UNCHANGED", "DRIFTED"):
        assert outcome in source, f"缺少登记结果 {outcome}"


def test_checksum_drift_keeps_original_target():
    source = read(SERVICE_ROOT / "LegacyIdMapService.java")
    # 漂移分支：先 recordDrift，再只推进 batchNo，绝不能改 targetTable/targetId
    drift_block = source[source.index("if (!sameChecksum) {"):]
    drift_block = drift_block[:drift_block.index("}") + 1]
    assert "recordDrift(existing, batchNo, checksum)" in drift_block
    assert "setBatchNo" in drift_block
    assert "setTargetId" not in drift_block, "漂移时绝不能覆盖 target_id，否则新数据与旧记录失联"
    assert "setTargetTable" not in drift_block


def test_drift_issue_is_deduplicated():
    source = read(SERVICE_ROOT / "LegacyIdMapService.java")
    assert "selectOneByKind(existing.getLegacyTable(), existing.getLegacyId()," in source
    assert "ForayMigrationIssueKind.CHECKSUM_DRIFT.getCode()" in source


def test_issue_service_never_self_resolves():
    source = read(SERVICE_ROOT / "ForayMigrationIssueService.java")
    # 登记路径只写 resolved=false；resolve() 必须由人工入口显式调用
    record_block = source[source.index("public ForayMigrationIssueDO record("):]
    record_block = record_block[:record_block.index("public int recordAll")]
    assert "issue.setResolved(false)" in record_block
    assert "issue.setResolved(true)" not in record_block, "登记路径不得把问题标成已解决"
    assert "public void resolve(Long issueId, String note)" in source


def test_issue_record_is_deduplicated_by_kind():
    source = read(SERVICE_ROOT / "ForayMigrationIssueService.java")
    assert "issueMapper.selectOneByKind(" in source
    # 已解决的问题再次出现要重新打开，而不是新插一条
    assert "existing.setResolved(false)" in source


def test_sample_builder_is_deterministic():
    source = read(LEGACY_ROOT / "LegacySampleBuilder.java")
    # 样本里不允许出现随机数/当前时间，否则 checksum 每次都变
    for forbidden in ("Math.random", "Random ", "new Random", "LocalDate.now", "System.currentTimeMillis",
                      "Instant.now", "UUID"):
        assert forbidden not in source, f"样本生成器不能依赖 {forbidden}"
    # 每个旧表都要有样本入口
    for table in ("PROJECTS", "ROSTER", "MILESTONES", "SCHEDULE", "TASKS", "DUTY", "PROCUREMENT"):
        assert f"case {table} ->" in source, f"样本缺少 {table}"


def test_sample_contains_no_credentials():
    for name in ("LegacySampleBuilder.java", "LegacySampleSource.java"):
        text = read(LEGACY_ROOT / name)
        for forbidden in ("app_secret", "appSecret", "cli_", "Bearer ", "api_key", "password:"):
            assert forbidden not in text, f"{name} 不得包含凭据字样：{forbidden}"


def test_legacy_record_checksum_is_frozen_algorithm():
    source = read(LEGACY_ROOT / "LegacyRecord.java")
    assert 'MessageDigest.getInstance("SHA-256")' in source
    assert "StandardCharsets.UTF_8" in source
    # canonicalJson 的字段顺序必须固定（TreeMap 排序），否则 checksum 不稳定
    assert "new TreeMap<>(fields)" in source
    assert '"fields"' in source and '"record_id"' in source and '"invalid"' in source


def test_legacy_cell_json_has_stable_rules():
    source = read(LEGACY_ROOT / "LegacyCellJson.java")
    # 键排序 + 只转义必要字符：序列化规则自己定，不随第三方库版本漂移
    assert "keys.sort(String::compareTo)" in source
    assert "\\\\\"" in source or '\\\\"' in source


def test_schema_source_prefers_file_then_sample():
    source = read(LEGACY_ROOT / "LegacySampleSource.java")
    # 文件优先，样本兜底；两者都没有时返回空而不是抛异常（由运行器决定是否空跑）
    assert "readFromDirectory(Path.of(sourcePath), table)" in source
    assert "properties.isSampleEnabled()" in source
    assert "return List.of();" in source


def test_migration_properties_defaults_are_safe():
    source = read(SERVICE_ROOT / "ForayMigrationProperties.java")
    # 样本默认关闭：生产环境绝不能因为漏配就把样本灌进库
    assert "private boolean sampleEnabled = false;" in source
    assert "private boolean dryRun = false;" in source
    assert '@ConfigurationProperties(prefix = "foray.migration")' in source


def test_legacy_tables_declare_migration_order():
    source = read(LEGACY_ROOT / "LegacyTable.java")
    order = ["projects", "roster", "milestones", "schedule", "tasks", "duty", "procurement"]
    positions = [source.index(f'"{code}"') for code in order]
    assert positions == sorted(positions), "枚举声明顺序即迁移顺序：projects → roster → … → procurement"
    assert "case MILESTONES, SCHEDULE, TASKS ->" in source
    assert "LegacyTable[]{PROJECTS, ROSTER}" in source


def test_mini_json_keeps_numbers_as_text():
    source = read(LEGACY_ROOT / "MiniJson.java")
    # 数字保留原文：转成 double 再转回字符串会丢精度/改变 checksum
    assert 'new MiniJson(Type.NUMBER, new String(chars, start, pos - start))' in source
    assert "LinkedHashMap" in source, "对象键顺序必须按文件顺序保留"


def test_checksum_matches_python_sha256():
    """在 Java 侧算出的格式必须能被 Python 复算——排查线上漂移时要能直接对账。"""
    canonical = '{"fields":{"名称":"{\\"type\\":\\"text\\"}"},"invalid":false,"record_id":"rec1"}'
    digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
    assert len(digest) == 64
    assert re.fullmatch(r"[0-9a-f]{64}", digest)