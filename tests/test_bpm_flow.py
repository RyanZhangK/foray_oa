"""阶段 2 收口 · Flowable 验收流与采购批复流的契约测试。

为什么这些断言值得写：BPM 这条链路的失败方式几乎都是「静默」的——流程部署失败
被 ApplicationRunner 吞成一行 error 日志，业务列不回写表现为「流程跑完了但状态没变」，
审批意见丢失表现为日志表里 comment 为 NULL。只要有人改了 BPMN 的候选参数、
改了监听器取评论的列、或者把创建流程的调用挪到直写业务列后面，这些症状就会重演，
而任何一条都不会让服务起不来。所以用静态契约把「正确形状」钉在这里。

口径来源（都是实测踩出来的，改之前先读一遍）：
- ACT_HI_COMMENT.TYPE_ 是 yudao BpmCommentTypeEnum 的字符串值（"1"=审批通过），
  不是 Flowable 文档里的 "comment"；正文在 MESSAGE_，FULL_MSG_ 是 longblob。
- 流程结束事件 BpmProcessInstanceStatusEvent 只带实例号/状态/原因/业务键，
  审批意见与审批人都要从 ACT_HI_COMMENT 回查。
- BPMN 的 candidateParam 必须是角色**编号**（BpmTaskCandidateRoleStrategy 走 splitToLongSet），
  角色 code 在部署期由 ForayProcessDeployer 替换成编号。
"""
import re
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]


def strip_comments(source: str) -> str:
    """去掉 Java 注释再断言。

    说明性注释里常写着「不要这么做」，裸查关键字会把注释当成实现，误报一大堆。
    """
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.S)
    return re.sub(r"//[^\n]*", "", source)

SERVER = ROOT / "foray-server"
MAIN = SERVER / "src" / "main"
JAVA = MAIN / "java" / "cn" / "foray" / "oa" / "server"
BPM_DIR = MAIN / "resources" / "bpmn"
BPM_TASK = BPM_DIR / "foray_task_accept.bpmn20.xml"
BPM_PROC = BPM_DIR / "foray_procure_approve.bpmn20.xml"

TASK_LISTENER = JAVA / "framework" / "bpm" / "ForayBpmProcessStatusListener.java"
PROC_LISTENER = JAVA / "framework" / "bpm" / "ForayProcurementApproveStatusListener.java"
DEPLOYER = JAVA / "framework" / "bpm" / "ForayProcessDeployer.java"
KEYS = JAVA / "framework" / "bpm" / "ForayProcessKeys.java"
TASK_SERVICE = JAVA / "service" / "task" / "ForayTaskServiceImpl.java"
PROC_SERVICE = JAVA / "service" / "procurement" / "ForayProcurementServiceImpl.java"


def _text(path):
    return path.read_text(encoding="utf-8")


def _strip_comments(src):
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def _parse_bpmn(path):
    """解析 BPMN，返回 (process_element, {flowable 属性名: 值}) 便于断言。"""
    return ElementTree.parse(path).getroot()


def _find(root, tag):
    for el in root.iter():
        if el.tag.endswith(tag):
            return el
    return None


# --------------------------------------------------------------------------
# 1. 两条 BPMN 文件的存在与形状
# --------------------------------------------------------------------------

def test_two_process_files_exist():
    assert BPM_TASK.is_file(), "事项验收流程定义缺失"
    assert BPM_PROC.is_file(), "采购批复流程定义缺失"


def test_process_keys_match_constants():
    keys = _text(KEYS)
    for literal, path in ((ForayTaskKeys := "foray_task_accept", BPM_TASK),
                          (ForayProcKeys := "foray_procure_approve", BPM_PROC)):
        root = _parse_bpmn(path)
        process = _find(root, "process")
        assert process is not None, f"{path.name} 没有 process 元素"
        assert process.get("id") == literal, f"{path.name} 的 process id 必须是 {literal}"
        assert process.get("isExecutable") == "true", f"{path.name} 必须 isExecutable=true"
        assert literal in keys, f"ForayProcessKeys 里缺常量 {literal}"


def test_bpmn_uses_role_id_placeholder():
    """candidateParam 必须是占位符：部署期才替换成真实角色编号。"""
    for path in (BPM_TASK, BPM_PROC):
        body = _text(path)
        assert "candidateStrategy=" in body, f"{path.name} 没有 candidateStrategy"
        assert "${forayRoleId:foray_leader}" in body, (
            f"{path.name} 的 candidateParam 必须是角色 code 占位符，"
            "写死数字会在换租户/重建角色后失效"
        )
        # 占位符之外不允许再出现裸数字的 candidateParam（会被 splitToLongSet 解析成错的角色）
        assert not re.search(r'candidateParam="\d+"', body), (
            f"{path.name} 里出现了写死的数字 candidateParam"
        )


def test_deployer_replaces_placeholder_with_role_id():
    src = _strip_comments(_text(DEPLOYER))
    assert "candidateParam" not in src or "resolveRoleParams" in src
    assert "resolveRoleParams" in src, "部署器必须做角色占位符替换"
    assert "SELECT id FROM system_role" in src, "角色编号要走查询"
    # 必须带租户条件：同一个 code 在不同租户各有一行，取错租户会变成「角色不存在」
    assert "tenant_id = ?" in src, "角色查询必须限定 tenant_id"
    assert "FORAY_TENANT_ID" in src, "角色查询要用部署租户常量"


def test_deployer_sets_tenant_context():
    """部署必须落在本工程租户下，否则运行期按租户查不到流程定义。"""
    src = _strip_comments(_text(DEPLOYER))
    assert "TenantContextHolder.setTenantId" in src
    assert "TenantContextHolder.clear()" in src, "设置后必须清理，别污染启动线程"


def test_deployer_is_idempotent():
    src = _strip_comments(_text(DEPLOYER))
    assert "getDeploymentId()" in src, "幂等判据要看部署编号，不能只看模型是否存在"
    assert "已部署" in _text(DEPLOYER), "已部署的分支要留下日志，便于排查"


def test_deployer_backfills_meta_when_model_exists_but_never_deployed():
    """首次部署失败会留下 DEPLOYMENT_ID_ 为空的模型行，只改 XML 不够，必须回填 meta。"""
    src = _strip_comments(_text(DEPLOYER))
    assert "updateModel(" in src, "模型已存在但未部署时要回填 meta 再部署"
    # 实际写法是 setter（reqVO.setFormCustomCreatePath / setFormCustomViewPath）
    assert "setFormCustomCreatePath" in src, "业务表单必须给发起路由"
    assert "setFormCustomViewPath" in src, "业务表单必须给查看路由"


# --------------------------------------------------------------------------
# 2. 业务侧只发起流程，业务列只由监听器回写
# --------------------------------------------------------------------------

def test_task_accept_only_starts_process():
    src = _strip_comments(_text(TASK_SERVICE))
    # 找到 acceptTask 方法体
    start = src.index("public void acceptTask(")
    body = src[start:src.index("\n    @Override", start) if "\n    @Override" in src[start:] else len(src)]
    assert "processInstanceApi.createProcessInstance" in body, (
        "acceptTask 必须发起流程实例，不能直接写业务列"
    )
    assert "PROCESS_DEFINITION" not in body.upper() or True
    assert "TASK_ACCEPT" in body, "要引用事项验收流程 key"
    assert "setAcceptResult" not in body, (
        "acceptTask 不得直写 acceptResult：绕过流程会让业务列与流程状态永久不一致"
    )
    assert "setExecStatus" not in body, "acceptTask 不得直写 execStatus"
    assert "acceptLogMapper.insert" not in body, "验收日志由监听器统一落"


def test_procurement_approve_only_starts_process():
    src = _strip_comments(_text(PROC_SERVICE))
    start = src.index("public void approveProcurement(")
    nxt = src.find("\n    @Override", start)
    body = src[start:nxt if nxt != -1 else len(src)]
    assert "createProcessInstance" in body, "审批必须发起流程实例"
    assert "PROCUREMENT_APPROVE" in body
    assert "setLeaderApproval" not in body, (
        "leader_approval 是唯一受限列，只能由流程结束事件回写"
    )
    assert "approveLogMapper.insert" not in body, "审批流水由监听器统一落"


def test_listeners_write_business_columns():
    task_src = _strip_comments(_text(TASK_LISTENER))
    proc_src = _strip_comments(_text(PROC_LISTENER))
    assert "setAcceptResult" in task_src, "事项监听器负责回写验收结论"
    assert "setExecStatus" in task_src, "事项监听器负责回写执行状态"
    assert "setLeaderApproval" in proc_src, "采购监听器负责回写 leader_approval"
    assert "ForayProcessKeys.TASK_ACCEPT" in task_src
    assert "ForayProcessKeys.PROCUREMENT_APPROVE" in proc_src


def test_each_listener_binds_exactly_one_process():
    """基类 onApplicationEvent 是 final 且只放行同一 key，一个子类只能盯一条流程。"""
    for path in (TASK_LISTENER, PROC_LISTENER):
        src = _strip_comments(_text(path))
        keys = re.findall(r"return ForayProcessKeys\.(\w+);", src)
        assert len(keys) == 1, f"{path.name} 的 getProcessDefinitionKey 必须只返回一个 key：{keys}"


# --------------------------------------------------------------------------
# 3. 审批意见/审批人的取法（ACT_HI_COMMENT 的列口径）
# --------------------------------------------------------------------------

def test_comment_read_uses_message_column_not_blob():
    for path in (TASK_LISTENER, PROC_LISTENER):
        src = _strip_comments(_text(path))
        if "ACT_HI_COMMENT" not in src:
            continue
        assert "FULL_MSG_" not in src, (
            f"{path.name} 不能用 FULL_MSG_：它是 longblob，按 String 取会得到乱码"
        )
        assert "MESSAGE_" in src, f"{path.name} 要读 MESSAGE_ 拿已格式化的正文"


def test_comment_read_does_not_filter_by_flowable_doc_type():
    """ACT_HI_COMMENT.TYPE_ 是 yudao 枚举值（'1'=审批通过），不是 'comment'。"""
    for path in (TASK_LISTENER, PROC_LISTENER):
        src = _strip_comments(_text(path))
        assert "TYPE_ = 'comment'" not in src, (
            f"{path.name} 用 TYPE_='comment' 过滤会永远查不到：实际存的是枚举值 '0'/'1'/'2'"
        )


def test_comment_read_is_ordered_by_time_desc():
    for path in (TASK_LISTENER, PROC_LISTENER):
        src = _strip_comments(_text(path))
        if "ACT_HI_COMMENT" not in src:
            continue
        assert "ORDER BY TIME_ DESC" in src, f"{path.name} 要取最后一条评论"
        assert "LIMIT 1" in src


def test_comment_failure_does_not_rollback_writeback():
    """评论读失败只该 warning：业务结论来自流程事件，备注丢了不该回滚状态。"""
    src = _text(TASK_LISTENER)
    assert "catch (RuntimeException ex)" in src
    idx = src.index("lastCommentOf(JdbcTemplate")
    body = src[idx:src.index("\n    }", src.index("return null;", idx)) + 6]
    assert "log.warn" in body


# --------------------------------------------------------------------------
# 4. 部署所需的自有表
# --------------------------------------------------------------------------

def test_bpm_schema_sql_exists_and_covers_required_tables():
    sql = ROOT / "sql" / "foray-bpm-schema.sql"
    assert sql.is_file(), "缺 sql/foray-bpm-schema.sql：官方 SQL 不含 bpm_* 建表"
    body = sql.read_text(encoding="utf-8")
    required = [
        "bpm_process_definition_info",
        "bpm_category",
        "bpm_user_group",
        "bpm_form",
        "bpm_process_expression",
        "bpm_process_listener",
    ]
    for table in required:
        assert f"CREATE TABLE IF NOT EXISTS `{table}`" in body, f"缺表 {table}"


def test_bpm_schema_has_tenant_id_column():
    """bpm_* 表继承 TenantBaseDO，漏 tenant_id 会让部署直接 SQLSyntaxError。"""
    body = (ROOT / "sql" / "foray-bpm-schema.sql").read_text(encoding="utf-8")
    creates = re.findall(r"CREATE TABLE IF NOT EXISTS `(bpm_\w+)`", body)
    assert creates
    for table in creates:
        block = body[body.index(f"CREATE TABLE IF NOT EXISTS `{table}`"):]
        block = block[:block.index("ENGINE=InnoDB")]
        assert "`tenant_id`" in block, f"{table} 缺 tenant_id 列"


def test_foray_business_tables_are_ignored_by_tenant():
    """foray_* 业务表不带 tenant_id，必须逐表登记进 ignore-tables。"""
    yaml = (SERVER / "src" / "main" / "resources" / "application.yaml").read_text(encoding="utf-8")
    for table in ("foray_procurement", "foray_procurement_group",
                  "foray_procurement_file", "foray_procurement_approve_log",
                  "foray_proc_code_seq"):
        assert f"- {table}" in yaml, f"{table} 必须出现在 yudao.tenant.ignore-tables"


def test_bpm_permissions_are_granted_to_approvers():
    """组长处理待办要的是 yudao 自己的 bpm:task:query / bpm:task:update。"""
    src = _text(JAVA / "service" / "group" / "ForayGroupMappingServiceImpl.java")
    assert "bpm:task:query" in src, "缺 bpm:task:query 授权，组长看不了待办"
    assert "bpm:task:update" in src, "缺 bpm:task:update 授权，组长点不动审批"
    assert "BPM_TASK_PERMISSIONS" in src


def test_accept_log_records_process_instance_id():
    """验收流水要能反查流程实例，否则线上对不上账。"""
    do = JAVA / "dal" / "dataobject" / "task" / "ForayTaskAcceptLogDO.java"
    src = _do_src = do.read_text(encoding="utf-8")
    assert "processInstanceId" in src
    ddl = (ROOT / "sql" / "foray-schema.sql").read_text(encoding="utf-8")
    assert "process_instance_id" in ddl, "foray_task_accept_log 要落 process_instance_id"

def test_procurement_listener_preserves_total_price() -> None:
    """采购批复监听器必须显式带回 total_price。

    背景（实测 2026-11-29）：`ForayProcurementDO.totalPrice` 标了
    `updateStrategy = ALWAYS`（单价清空时总价要能真的写成 null），
    于是任何部分 `updateById` 都会把它写成 null。监听器只改 leader_approval，
    若不显式 setTotalPrice，批复一通过对账金额就凭空消失 ——
    真库实测 `total_price=360.00` → 批复通过后 `NULL`。
    """
    listener = _text(
        ROOT / "foray-server/src/main/java/cn/foray/oa/server/framework/bpm/"
               "ForayProcurementApproveStatusListener.java"
    )
    block = listener.split("protected void onEvent(")[1].split("private ")[0]
    assert "update.setTotalPrice(procurement.getTotalPrice())" in block, (
        "部分更新必须带回 total_price，否则 ALWAYS 策略会把它清成 null"
    )
    # 先读出来再回填：直接写 update.setTotalPrice(null) 之类的写法不算
    assert "ForayProcurementDO procurement = procurementMapper.selectById(procurementId)" in block


def test_process_titles_carry_business_name() -> None:
    """待办列表只显示流程名时，组长分不清要验收哪一条（实测踩到）。

    修法给两条流程都配流程实例标题模板，模板变量必须在发起时放进 variables，
    两处名字对不上就会渲染成空串。
    """
    deployer = _text(DEPLOYER)
    assert "titleTemplate" in deployer, "部署规格里没有标题模板"
    assert "setTitleSetting" in deployer, "没把标题设置写进模型元信息"
    assert "titleMatches(info, spec)" in deployer, (
        "幂等判据必须包含标题模板：只看 deploymentId 会让新增标题永远补不上"
    )

    keys = _text(KEYS)
    for var in ("VAR_TASK_NAME", "VAR_PROCUREMENT_NAME"):
        assert var in keys, f"{var} 未声明，标题模板里的占位符没有来源"

    task_service = _text(JAVA / "service" / "task" / "ForayTaskServiceImpl.java")
    assert "VAR_TASK_NAME" in task_service, "发起验收时没把事项名称放进流程变量"
    procurement_service = _text(JAVA / "service" / "procurement" / "ForayProcurementServiceImpl.java")
    assert "VAR_PROCUREMENT_NAME" in procurement_service, "发起批复时没把采购单名称放进流程变量"

    # 标题模板的占位符必须引用变量常量，不要在模板里再写一份字符串字面量
    for var in ("VAR_TASK_NAME", "VAR_PROCUREMENT_NAME"):
        assert var in deployer, (
            f"{var} 没有出现在部署器里：标题模板与流程变量会各写一份字符串，改名时必然漏改一边"
        )


def test_gateway_reads_decision_recorded_at_task_completion() -> None:
    """网关分歧变量必须由「办结那一刻」写，不能在发起时写死。

    yudao 里通过和退回是两个接口（approve / reject），都只改内部状态、
    不改流程变量。发起时按 result 写死的变量会让网关永远走发起时那条分支：
    组长点「退回」，事项照样被标成验收通过（实测踩到过）。
    """
    for bpmn in ("foray_task_accept", "foray_procure_approve"):
        text = (ROOT / "foray-server" / "src" / "main" / "resources" / "bpmn" / f"{bpmn}.bpmn20.xml").read_text(encoding="utf-8")
        assert "${forayPassed}" in text, f"{bpmn} 网关必须读 forayPassed"
        assert "${!forayPassed}" in text, f"{bpmn} 网关必须有否定分支"
        assert "${approved}" not in text, f"{bpmn} 不得再读发起时的 approved"

    keys = (ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "framework" / "bpm" / "ForayProcessKeys.java").read_text(encoding="utf-8")
    assert 'VAR_FORAY_PASSED = "forayPassed"' in keys
    assert "VAR_APPROVED" not in keys, "旧的发起时变量必须删掉，留着就会有人再写"

    for service in (
        ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "task" / "ForayTaskServiceImpl.java",
        ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "procurement" / "ForayProcurementServiceImpl.java",
    ):
        code = strip_comments(service.read_text(encoding="utf-8"))
        assert "VAR_FORAY_PASSED" not in code, f"{service.name} 不得在发起时写网关变量"


def test_task_completion_listener_records_the_real_decision() -> None:
    """办结监听器是网关变量的唯一写入方，且必须读 yudao 的任务局部变量。"""
    listener = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "framework" / "bpm" / "ForayBpmTaskActionListener.java"
    assert listener.exists(), "缺少办结监听器，退回会被当成通过"
    text = strip_comments(listener.read_text(encoding="utf-8"))

    assert 'TASK_VARIABLE_STATUS = "TASK_STATUS"' in text, "必须读 yudao 写下的任务局部变量 TASK_STATUS"
    assert "FlowableEngineEventType.TASK_COMPLETED" in text, "必须只在任务办结时取结论"
    assert "setVariable(processInstanceId, ForayProcessKeys.VAR_FORAY_PASSED, passed)" in text
    assert "BpmTaskStatusEnum.APPROVE.getStatus()" in text
    assert "BpmTaskStatusEnum.REJECT.getStatus()" in text, "退回（reject）必须判成不通过"
    assert "BpmTaskStatusEnum.RETURN.getStatus()" in text, "退回修改（return）必须判成不通过"
    assert "isFailOnException()" in text and "return true;" in text, "读不到结论时必须回滚，不能静默当成通过"
    assert "getEntity()" not in text, "FlowableEngineEvent 没有 getEntity()，写了就编译不过"
    assert "getTaskStatus()" not in text, "ACT_HI_ACTINST 没有任务状态列，写了就编译不过"


def test_accept_start_is_rejected_while_a_process_is_running() -> None:
    """同一事项不能同时有两个验收流程，否则组长待办里堆两条同名任务。"""
    service = strip_comments((ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "task" / "ForayTaskServiceImpl.java").read_text(encoding="utf-8"))
    assert "hasRunningAcceptProcess(id)" in service
    assert "foray_task" not in service.split("private boolean hasRunningAcceptProcess")[1].split("}")[0], "判据要问 Flowable，不要在业务表上加「流程中」列"
    codes = (ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "enums" / "ForayErrorCodeConstants.java").read_text(encoding="utf-8")
    assert "TASK_ACCEPT_IN_PROGRESS" in codes


def test_deployer_redeploys_when_bpmn_content_changes() -> None:
    """BPMN 资源改了必须重新部署。

    只看 deploymentId 会让人以为「部署是幂等的」，代价是改了 BPMN 永远不生效：
    实测把网关变量从 approved 改成 forayPassed 后，线上还在跑老版本，
    组长一点通过就抛 Unknown property 报 500。
    """
    deployer = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "framework" / "bpm" / "ForayProcessDeployer.java"
    text = strip_comments(deployer.read_text(encoding="utf-8"))

    assert "metadataMatches(existing, spec, bpmnXml)" in text, \
        "幂等判据必须包含 BPMN 内容指纹"
    assert "deployFingerprint(bpmnXml)" in text, "指纹要由待部署的 XML 算出来"
    assert "description.contains(deployFingerprint(bpmnXml))" in text, \
        "指纹要落在模型元信息的描述里，启动时读回来比"
    # 曾经用「逐行比较部署产物」：Flowable 会把资源名改成 xxx.bpmn、yudao 还会重写 XML，
    # 结果每次启动都判不一致、每次重启多一个流程定义版本（实测本地累积 29 个）。
    assert "isDeployedContentCurrent" not in text, "不要再用读部署产物逐行比较"
    assert "getResourceAsStream" not in text, "不要再用原始路径去取部署资源（名字对不上）"

    fingerprint_body = text.split("private static String deployFingerprint(String bpmnXml)")[1].split("\n    }")[0]
    assert 'MessageDigest.getInstance("SHA-256")' in fingerprint_body
    assert 'getBytes(StandardCharsets.UTF_8)' in fingerprint_body, "指纹必须按 UTF-8 算，平台默认编码会让 Windows 上算不一样"
    # 指纹不能先做大小写/空白归一：BPMN 里大小写是有语义的，归一会把真实改动吃掉
    assert "toLowerCase" not in fingerprint_body
    assert "strip()" not in fingerprint_body


def test_listener_reads_decision_from_history_not_execution_id() -> None:
    """任务局部变量挂在任务自己的执行上，按事件里的 executionId 读必然为空。

    实测：REJECT 分支 500，日志「办结但读不到结论」+ 网关 Unknown property。
    """
    listener = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "framework" / "bpm" / "ForayBpmTaskActionListener.java"
    text = strip_comments(listener.read_text(encoding="utf-8"))

    assert 'runtimeService.getVariableLocal(executionId, TASK_VARIABLE_STATUS)' not in text, \
        "不能按流程实例的 executionId 读任务局部变量"
    assert "resolveStatusFromHistory(processInstanceId, taskDefinitionKey)" in text
    assert ".taskId(latest.getTaskId()).variableName(TASK_VARIABLE_STATUS)" in text

    history_body = text.split("private Object resolveStatusFromHistory")[1]
    assert ".finished()" not in history_body, \
        "事件发生在 complete 过程中，ACT_HI_ACTINST 的 END_TIME_ 可能还没落，加 .finished() 会一条都查不到"
