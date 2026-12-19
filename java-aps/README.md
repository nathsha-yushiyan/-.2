# 一木乐业机加排产系统（正式 MVP）

面向机加订单的工序级排产、版本对比、异常处理、工序报工和审计系统，定位是**便于二次开发的企业排产系统**：业务分层清晰（controller/service/persistence/mapper），前端为零构建原生 HTML/JS，排产规则集中可替换，Excel 导入通过「原生适配层 + 通用映射」支持新增厂家表型，244 个自动化测试为二开改动兜底。比赛功能与现场验收以 PC 浏览器为准，应用共用同一个 Spring Boot 服务和 MySQL 数据库，不需要 Node 构建链或公网 CDN。

> 当前状态：M0—M4 的代码、自动化测试、原生 Windows 脚本、Docker 单机交付配置及本机虚拟数据验证已完成。**真实主数据核对、接收方现场重启/备份恢复、另一台 PC 内网验收仍必须在实际使用环境完成。** 既有响应式样式不代表本轮已完成手机专项验收；本轮不扩展手机端功能。未完成现场验收前，不应把系统视为正式上线。

原概念 Demo 是独立的本地参考工程，不包含在本仓库中；本工程不会直接改写原 Demo。

## 1. 功能边界

当前已实现：

- 订单新增、交期/数量/路线修改及原因留痕、逾期核查、日期筛选、稳定分页和订单工序快照；
- 设备、人员、资格、替代关系、产线、工艺工时、班次和日历例外的数据装配；
- 按内部交期优先的有限能力排产，设备与具备资格的人员同时占用，支持多批次、工序拆分、外协、返工和冻结/锁定任务；
- 三轴优先使用三轴设备，产能不足且其他兼容设备空闲时才跨组替代；默认不启用客户等级优先；
- 试排草稿、父版本、方案试算、发布、基线、多版本比较、排产硬冲突校验、未分配风险确认、甘特图、设备/人员负荷和 CSV 导出；
- 设备停机、人员请假及恢复/取消，不静默覆盖已发布计划；
- 工序报工、合格/不合格数量校验、幂等提交、并发防超量和报工流水；
- 会话登录、BCrypt 密码、CSRF、`ADMIN / PLANNER / OPERATOR` 基础角色、岗位权限包、个人允许/拒绝覆盖和产线数据范围；
- 管理员账号新增、编辑、启停、人员绑定和重置密码；
- Excel 导入预览（设备、人员、工艺工时、在制订单）：先解析校验、人工确认后才提交，支持错误行导出和字段映射保存；**厂家原始 Excel 可直接上传**（设备清单合并编号自动展开、人员技能表部门合并单元格回填与自动编号、在制总表多行表头与未完成数量过滤、工时定额卡宽表转工序），支持姓名/质量编号脱敏；订单页另提供标准订单 Excel 模板和逐行导入结果；
- 可选体验账号开关（默认关闭），一键生成带【体验】前缀的四个角色账号，首次登录强制改密，登录页仅在账号确实存在且启用时显示初始密码提示；
- 登录、订单、工艺、排产、发布、异常、报工和账号审计。

当前明确不包含：设备效率系数、全局遗传算法或任意条件下的最优解承诺、APK/小程序、公网部署和自动开机常驻服务。客户等级/急单策略虽可配置，但比赛默认口径仍是交期优先、同类设备优先、不足时替代溢出；复杂现场职权、真实生产编号前缀、工艺路线、设备/人员资格、班次和工时仍需现场确认。`YM-DEMO-` 只是虚拟前缀。

## 2. 运行环境

- Windows 10/11，建议 64 位；
- JDK 21，`java -version` 能显示 21；
- MySQL 8.0；
- Maven 3.9+，或使用本机 IntelliJ IDEA 自带 Maven；
- 浏览器：近期版本的 Edge 或 Chrome，使用 PC 视口验收。

应用使用 `Asia/Shanghai` 业务时区，数据库为 `DATETIME`，不做 UTC 转换。请保持 Windows 和 MySQL 时区/时间准确。

## 3. Docker 部署（推荐交付方式）

接收方优先阅读 **`docs/交付部署手册.md`**。Docker 方式不需要在宿主机安装 JDK、Maven 或 MySQL，应用与数据库运行在两个容器中，MySQL 数据保存在命名卷 `yimu-aps-mysql-data`。

联网构建机：

```bat
copy .env.example .env
rem 编辑 .env，设置两个不同的强密码；真实数据环境同时关闭演示业务数据和演示账号，并设置 APS_ADMIN_INITIAL_PASSWORD
ops\docker\build.cmd
ops\docker\up.cmd
```

离线目标机先加载交付镜像：

```bash
docker load -i yimu-aps-images-0.1.0.tar
```

然后解压运行包、配置 `.env` 并执行 `ops\docker\up.cmd`。默认仍只绑定 `127.0.0.1:8080`；MySQL 不发布宿主机端口。备份使用 `ops\docker\backup.cmd`，独立测试库恢复使用 `ops\docker\restore-test.cmd`。

不要执行 `docker compose down -v`，除非已明确要删除全部数据库数据。当前 Compose 是单机内网交付方案，不代表高可用集群或公网安全方案。

## 4. 原生 Windows 首次安装（不用 Docker 时）

### 4.1 准备独立数据库

用 MySQL 管理员在本机执行（密码请换成强密码，不要把真实密码写进 Git、截图或聊天记录）：

```sql
CREATE DATABASE yimu_aps
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE USER 'yimu_app'@'localhost' IDENTIFIED BY 'REPLACE_WITH_A_STRONG_PASSWORD';
CREATE USER 'yimu_app'@'127.0.0.1' IDENTIFIED BY 'REPLACE_WITH_A_STRONG_PASSWORD';

GRANT ALL PRIVILEGES ON yimu_aps.* TO 'yimu_app'@'localhost';
GRANT ALL PRIVILEGES ON yimu_aps.* TO 'yimu_app'@'127.0.0.1';
```

Flyway 首次启动会自动建表。不要把本系统连接到其他业务系统数据库，也不要在未知库上执行清理、恢复或迁移回滚。

### 4.2 建立本机配置

在项目根目录执行：

```bat
copy config\local-env.example.cmd config\local-env.cmd
notepad config\local-env.cmd
```

`config\local-env.cmd` 已被 `.gitignore` 忽略。按实际环境修改：

- `APS_DB_HOST / PORT / NAME / USERNAME / PASSWORD`；
- `APS_DB_URL` 中的主机、端口和库名，应与上面一致；
- 首次本机验收保持 `APS_SERVER_ADDRESS=127.0.0.1`；
- `APS_MYSQL_BIN` 指向 MySQL 的 `bin` 目录（备份/恢复脚本需要）。

如果不希望把数据库密码保存在配置文件中，可将 `APS_DB_PASSWORD` 留空；备份/恢复脚本会隐藏输入密码。应用启动则仍需通过环境变量或本机配置提供密码。若密码中包含百分号，在 CMD 配置文件中需写成两个百分号。

### 4.3 构建并启动

```bat
ops\windows\build.cmd
ops\windows\start.cmd
```

构建脚本默认执行 `mvn -DskipTests package`。如需传入 Maven 参数，可执行 `ops\windows\build.cmd <参数>`；运行 `test` 前必须按第 9 节配置独立的 `yimu_aps_test` 和 `APS_TEST_DB_*`，不能让测试指向正式库。

启动成功后访问：

```text
http://127.0.0.1:8080/login.html
```

首次启动会自动执行数据库迁移。若不存在启用的 ADMIN，必须在 `config\local-env.cmd` 中设置 8—72 位的 `APS_ADMIN_INITIAL_PASSWORD`，系统才会创建首个 `admin`；未设置或不合规时启动失败。已有启用 ADMIN 时不会重置密码。

只有显式设置 `APS_SEED_DEMO_USERS=true` 的隔离演示环境才会创建 `planner/operator` 演示账号；生产环境应设为 `false`。**关闭开关不会删除旧版本已经创建的账号。任何内网或真实数据使用前，仍须修改旧默认密码、停用不用的账号，并为实际使用人建立独立账号；操作员必须绑定本人的有效人员档案。**

需要给评审/参观人员提供试玩账号时，可在隔离演示环境**同时**显式设置 `APS_SEED_TRIAL=true` 与 `APS_CONFIRM_INSECURE_DEMO=true`（两者默认均为 `false`；只开一个时应用拒绝启动，不会静默放行）：系统创建 `trial-admin / trial-planner / trial-operator / trial-inspector` 四个带【体验】前缀的账号（检验员为操作员角色加检验岗位权限），统一初始密码由 `APS_TRIAL_PASSWORD` 指定（未设置时为 `Aps@trial123`），**首次登录强制修改密码**。真实数据环境不要开启该开关；关闭开关同样不会删除已创建的体验账号，应在账号管理页停用或删除。

停止应用：在运行应用的命令行窗口按 `Ctrl+C`。MySQL 服务保持运行；不要直接删除 MySQL 数据目录。

## 5. 日常使用顺序

1. 计划员维护/核对设备、人员、资格、替代关系、工艺工时和班次；
2. 新增订单，确认生产编号、客户订单号、数量、交期和工艺路线；
3. 生成试排，查看甘特、延期风险、设备/人员负荷和版本差异；
4. 确认后发布；必要时把某个版本设为基线；
5. 异常发生时登记停机/请假，再生成新的试排并比较影响；
6. 操作员按工序报工，订单完成数量以最后一道工序的合格进度为准；
7. 需要追溯时查看版本、任务、报工流水和管理员审计。

保存订单、修改交期、报工或登记异常**不会自动覆盖已发布计划**。新增订单后自动生成的也只是 `ORDER_CHANGE` 草稿；是否发布由计划员确认。

### 5.1 Excel 批量导入（含厂家原表直导）

「数据导入」页按业务类型（设备、人员、工艺工时、在制订单）上传 Excel/CSV：系统先解析并给出**预览**（字段识别结果、错误行、告警），确认无误后才提交入库；错误行可导出 CSV 修改后重传，字段映射可保存复用。单文件上限 10MB、20000 行、512 个有效列。

可下载标准模板填写；以下**厂家原始表格可直接上传**，系统自动识别原表结构（原表直导默认开启，`mappingJson` 中设 `"nativeLayout":"off"` 可关闭）：

- `设备清单2509.xls`：合并编号（如 `YM-SC-CNC06、08`）自动展开为多台设备，推断设备组/规格/尺寸；
- `主要设备清单-YM2612.xls`：`隶属车间` 映射为产线（车间名与系统产线编码不一致时用 `native.lineCodeMap` 映射）；
- `现有人员技能等级划分.xlsx`：部门合并单元格自动向下填充，人员编号按行自动生成（默认 `P001` 起，可用 `native.personCodePrefix` 改前缀），技能等级取高级/中级/初级；
- `生产在制总表参考.xlsx`：两行表头，只导入未完成数量大于 0 且未交付/退料/取消的行；订单编号缺失回退生产编号、名称缺失回退图号、交期缺失回退下单日期（均逐行告警）；工件尺寸按名称/图号关键字粗推，提交前需核对；
- `技术工时统计-参考.xlsm`：工时定额卡片按「加工机台 × 数量桶」宽表展开为工序，机台作为工艺组（不绑定具体设备），首件调试/单件时间分别作为准备/单件工时（分钟）；质量检验、库房入库也作为工序导入并告警，可在预览中取消。

高级选项在导入页「高级」面板的 `mappingJson` 中填写，例如：

```json
{
  "desensitize": true,
  "native": {
    "defaultLineCode": "L01",
    "personCodePrefix": "P",
    "lineCodeMap": {"精工车间": "L01", "空天车间": "L02"}
  }
}
```

`desensitize:true` 对人员姓名（仅留姓氏）和质量编号/系列号掩码，客户编号保留；`native.defaultLineCode` 为定额卡新工艺路线指定默认产线（须已存在）。导入在制订单不会补造历史报工：工序进度一律从 0 开始，未完成数量仅随导入记录暂存。

## 6. 原生 MySQL 备份与独立恢复演练（Docker 部署见交付手册）

### 6.1 备份

```bat
ops\windows\backup.cmd
```

默认在项目 `backups\` 下生成：

```text
yimu_aps-yyyyMMdd-HHmmss.sql
yimu_aps-yyyyMMdd-HHmmss.sql.counts.txt
yimu_aps-yyyyMMdd-HHmmss.sql.manifest.json
```

备份使用 `mysqldump --single-transaction`，密码通过 `MYSQL_PWD` 传给客户端，不放在命令行参数中。备份期间不要执行数据库迁移或升级应用。应定期把 SQL 及计数/清单文件复制到另一块磁盘或受控的安全位置；只备份在同一台电脑上不能防硬盘损坏或误删除。

本机空密码的独立测试实例可显式加 `-AllowEmptyPassword`；真实数据库不应使用空密码。

### 6.2 恢复到全新测试库

```bat
ops\windows\restore-test.cmd backups\yimu_aps-yyyyMMdd-HHmmss.sql
```

也可以指定一个新的测试库名：

```bat
ops\windows\restore-test.cmd D:\path\backup.sql -TargetDatabase yimu_aps_restore_check01
```

脚本有以下保护：

- 目标库必须以 `yimu_aps_restore_` 开头；
- 目标已存在时立即拒绝，不覆盖任何表；
- 拒绝包含 `USE`、`CREATE DATABASE`、`DROP DATABASE` 等切库/建库语句的转储；
- 不允许目标为 `yimu_aps` 或 `yimu_aps_test`；
- 恢复后核对订单、工序、报工、排产版本、任务、用户和审计行数。

恢复账号需要有创建新 schema 和在新 schema 中建表的权限。日常 `yimu_app` 账号若没有该权限，请在恢复演练时临时使用本机数据库管理员账号，不要把管理员密码长期保存在普通应用配置中。

恢复失败时，脚本会保留半成品测试库供排查，不会自动删除。**脚本不会把应用切换到恢复库；真实数据恢复到正式库也不在自动脚本范围内。** 正式库恢复必须先停止应用、另做当前备份、由数据库负责人确认方案并单独执行。

## 7. 内网 PC 访问（人工执行）

在完成账号密码、真实主数据和本机重启验收前，继续使用 `127.0.0.1`，不要开放内网。

确认要开放后：

1. 给运行电脑设置固定内网 IP 或在路由器上做地址保留；
2. 确认当前网络是受信任的“专用网络”，不要在公共 Wi-Fi 或不可信网络开放；
3. 原生部署将 `config\local-env.cmd` 的 `APS_SERVER_ADDRESS` 改为运行电脑的实际内网 IPv4；Docker 部署将 `.env` 的 `APS_DOCKER_BIND` 改为该地址，例如 `192.168.1.50`，然后重新执行 `docker compose up -d`。不建议直接监听所有网卡；IP 改变后需同步修改；
4. 由用户或现场管理员检查 Windows 防火墙，只允许**专用网络、指定内网网段、TCP 8080**入站。不要做路由器端口映射、DMZ 或公网暴露；
5. 在另一台内网 PC 的 Edge/Chrome 访问：

   ```text
   http://192.168.1.50:8080/login.html
   ```

6. 分别用计划员、操作员账号验证权限、报工和刷新后的数据；
7. 如不再需要内网访问，把绑定地址改回 `127.0.0.1` 并移除相应入站规则。

当前内网 MVP 使用 HTTP 会话，未配置 HTTPS。只应在受信任的专用内网传输虚拟/已批准的数据；跨互联网、不可信无线网络或等保/保密要求不明确时，必须先由现场负责人评估 TLS、VPN 和访问控制，不能自行穿透公网。

电脑睡眠、休眠、关机或 IP 变化都会导致其他 PC 无法访问。试运行期间建议接通电源、设置为不睡眠，并保持 MySQL 与应用运行。当前未配置开机自启或后台服务；重启电脑后需按日常启动步骤重新启动。手机端不属于本轮比赛验收范围，既有响应式页面也未在本轮重新做真实手机和触摸手势验证。

## 8. 切换到真实主数据

不要直接在已有演示数据的库上把 `APS_SEED_DEMO` 改成 `false` 就认为演示数据已消失：该开关只阻止后续订单、设备等演示主数据初始化，不会删除已有订单、设备、人员或排产记录。`APS_SEED_DEMO_USERS=false` 也只停止创建新的 `planner/operator` 演示账号，不会删除或停用旧账号；必须按第 4 节人工修改密码并停用不需要的账号。

正式试运行建议使用**全新的空 schema**，并在首次启动前设置：

```bat
set "APS_SEED_DEMO=false"
set "APS_SEED_DEMO_USERS=false"
rem 仅全新、尚无启用 ADMIN 的数据库需要设置；不要把真实密码提交到 Git
set "APS_ADMIN_INITIAL_PASSWORD=请替换为强初始管理员密码"
set "APS_PRODUCTION_NO_PREFIX=请替换为已确认的真实规则"
```

然后由计划员/现场负责人录入并核对：

- 产线、设备组别、行程/尺寸和兼容关系；
- 人员及设备资格；
- 工序路线、准备工时、单件工时和默认设备组；
- 班次、休息、日历例外和停机口径；
- 订单生产编号、客户订单号、数量和交期；
- 已开工/已完成的在制订单如何迁入。

工艺路线修改只影响之后创建的订单；已有订单保留下单时的工序快照。若真实生产编号包含客户前缀、多位流水、零件或批次规则，应先确认规则再调整发号实现，不能继续把 `YM-DEMO-` 当作企业标准。

真实资料不得上传到外部 AI、公共网盘或未经批准的第三方服务。开发、测试和演示继续使用虚拟/脱敏数据。

## 9. 自动化测试

集成测试必须通过 `APS_TEST_DB_URL` 显式指定独立测试库，并设置对应的 `APS_TEST_DB_USERNAME`、`APS_TEST_DB_PASSWORD`；未提供连接地址时测试配置会直接启动失败，避免误连默认数据库。测试会清理测试表，但 Flyway 配置为禁止 clean。不要指向开发库、正式库或其他业务系统数据库。

```bash
APS_TEST_DB_URL='jdbc:mysql://127.0.0.1:3307/yimu_aps_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false' \
APS_TEST_DB_USERNAME=root \
APS_TEST_DB_PASSWORD='' \
mvn test
```

请按本机实际端口、账号和密码修改。没有 MySQL 时不能用 H2 结果代替真实 MySQL 验证。

截至 2026-12-19，使用独立 MySQL 测试库执行的全量自动化测试为 **244 个测试，0 failures、0 errors、0 skipped**，覆盖订单/工艺/多批次与拆分/排产校验和发布/冻结与方案比较/报工/质量/外协/逾期核查/标准订单导入及厂家原表直导/权限/审计等模块。上述是开发环境虚拟数据证据，不等于浏览器全流程、真实内网或现场业务验收；Docker 镜像、真实登录和历史验收记录以 `docs/人工验收清单.md` 为准，其中早期勾选记录不视为本轮重新验收。

## 10. 二次开发扩展点

系统按通用企业排产平台设计，厂家差异通过配置和适配器消化，而不是改核心代码：

- **新增一种厂家 Excel 表型**：在 `com.machining.aps.importer` 中实现 `NativeLayout` 并注册到 `NativeLayouts`，无需改动通用导入流程；参考已内置的设备、人员、在制、工时定额四个适配器及 `NativeLayoutTest`；
- **调整排产规则**：规则集中在 `schedule` 包的输入装配与排程器内（交期优先、三轴优先、设备/人员同时占用），排产器为纯函数式调用，可用 `SchedulerEdgeCasesTest` 方式补纯单测后替换策略；
- **增加业务字段/表**：只追加 `db/migration/` 新版本 SQL，不修改历史迁移；DTO 与持久化实体分离，接口改动不波及数据库结构；
- **新增页面**：`static/` 下直接增加原生 HTML/JS 页面即可，无需构建链；通用表格/分页/表单工具在 `static/common.js`；
- **角色与权限**：`SecurityConfig` 粗粒度 + 方法级 `@PreAuthorize`，新增岗位权限模板走 `auth` 包，`RoleEndpointMatrixIntegrationTest` 会兜底校验权限矩阵；
- **二次开发前**：先读 `docs/项目结构与角色说明.md`，改动后跑 `mvn test`（当前 244 个测试，涉及 MySQL 的集成测试必须跑真实库，不用 H2 代替）。

## 11. 常见问题

- **端口被占用**：修改 `APS_SERVER_PORT`，或找到并停止旧的测试应用；不要结束不认识的 Java 进程。
- **连不上 MySQL**：检查服务是否启动、端口是否为 3306/3307、账号 Host 是否匹配以及 `APS_DB_URL` 是否一致。
- **Flyway 校验失败**：不要随意删除 `flyway_schema_history` 或修改已执行迁移。先备份，再由开发人员核对迁移版本和校验和。
- **其他 PC 打不开**：确认两台电脑在同一内网、运行电脑未睡眠、绑定的是内网 IP、防火墙仅对专用网络和内网网段放行，以及 URL 端口正确。手机端不属于本轮验收范围。
- **备份找不到 MySQL 工具**：把 `APS_MYSQL_BIN` 改为实际 `bin` 目录，或将 `mysql.exe`、`mysqldump.exe` 所在目录加入 PATH。
- **页面时间/日期不一致**：检查 Windows、MySQL 和 JVM 时区；不要把数据库 `DATETIME` 擅自改成 UTC 时间戳。
- **修改密码后旧会话仍有效**：当前会话有正常退出和失效机制；如怀疑账号泄露，应由管理员停用账号并排查审计，必要时重启应用使所有会话失效。

## 12. 文档索引

- `docs/项目结构与角色说明.md`：目录分层、三个角色的权限矩阵、页面职责，以及未来拆分独立管理端/PC/H5 应用的边界；
- `docs/交付部署手册.md`：面向接收方运维人员的 Docker、离线交付、备份、升级和内网部署说明；
- `docs/人工验收清单.md`：接收方现场必须执行的验收、记录和签字项；
- `docs/比赛演示动线.md`：比赛/评审 10–15 分钟演示脚本（体验账号、五份原表直导、排产对比、报工闭环）；
- 私人学习任务卡、diff 和练习证据仅保存在本机 `ops/local/learning/`，不随 GitHub 或交付包分发。

代码分层为 `Controller → Service → Mapper/XML 或注解 SQL → MySQL`，接口 DTO 与数据库实体分离。数据库变更只通过 `src/main/resources/db/migration/` 中的版本化 SQL 追加。
