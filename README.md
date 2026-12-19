# 一木乐业智能排产与进度管控系统

对应榜单 **WJ-2026-04：精密加工 AI 智能排产与进度管控系统**，应用场景为成都一木乐业科技有限公司的多品种、小批量精密加工生产。

企业当前主要依靠人工经验和 Excel 跟产，存在订单工序分散、漏跟、交期风险发现滞后、设备瓶颈随订单变化、人员技能与设备能力不匹配等问题。系统需要围绕**交期优先、工艺顺序、设备与人员双重有限产能、兼容设备替代、异常重排和工序进度追溯**提供可落地的辅助。

业务规则、最新补充答疑、两套实现的功能对照和建议演示流程，见 **[比赛方案与演示说明](比赛方案说明.md)**。原始企业表格、人员姓名、客户订单、图号和图纸不进入本仓库。

当前版本是可运行的**最小可用系统（MVP）**：谷的页面、示例数据和交互改进已合并；初始排产和数据读取仍使用备用实现。刘的 `scheduler.py` / `data_loader.py` 提交后，可在保持页面、校验和重排接口不变的前提下替换内部算法。

> 仓库中的 `java-aps/` 是另一套独立的 Spring Boot + MySQL 实现，包含订单、工序报工、权限审计、排产版本和 Docker 部署。它与上述 Python/Streamlit 版本目前尚未完成数据模型或 API 互通，不能把“放在同一仓库”视为已经完成集成。

## 已实现功能

- 内置脱敏示例数据，也可上传标准 Excel 工作簿；
- 按交期和工艺路线生成初始排产；
- 检查工序先后、设备/人员时间重叠、人员技能等级、设备类别、停机区间；
- 排产明细表、设备甘特图、订单延期和硬冲突提示；
- 紧急插单：已开工任务保持不动，紧急订单优先，失败时保留原计划；
- 设备故障重排：优先替代设备，其次安排到故障结束后，人员停机同样纳入约束；
- 撤销上一次重排；
- 周负荷与接单：按“周 × 设备类别”对比负荷和产能，提示高负荷/超载；新订单 What-if 试算不覆盖当前计划；
- 导出包含“排产明细、校验问题、汇总”的 Excel；
- 本地运行，不依赖在线 AI、付费 API 或账号。

## 启动方法

推荐 Python 3.11 或 3.12。

### Windows 一键启动

1. 在项目目录打开终端，安装依赖：

   ```bash
   python -m pip install -r requirements.txt
   ```

2. 双击 `start.bat`。
3. 浏览器打开终端显示的地址，通常是 `http://localhost:8501`。

也可以手动启动：

```bash
python -m streamlit run app.py
```

## 使用流程

1. 保留“内置示例数据”，或下载导入模板、填写后上传；
2. 设置计划开始时间；
3. 点击“开始排产”；
4. 在“排产明细”“设备甘特图”“校验与延期”中检查结果；
5. 在“紧急插单”或“设备故障”页执行动态重排；
6. 在“周负荷与接单”页查看周负荷、调整每台设备周可用工时，或进行不覆盖当前计划的新订单试算；
7. 在左侧点击“导出 Excel 到 output/”，结果保存到项目 `output/` 目录；也可以点“或直接下载 Excel”直接下载。

## Excel 数据格式

标准导入文件包含以下工作表：

- `orders`：订单/生产编号、产品图号、数量、交期等；
- `operations`：产品、工序号、顺序、设备类别、准备工时、单件工时、技能要求；
- `machines`：设备编号、设备类别；
- `workers`：人员编号；
- `skills`：人员、工序或技能、等级；
- `calendars`：可选的停机/故障/保养区间。

可直接使用 `data/import_template.xlsx` 填写。真实在制品、工艺路线、设备和技能表的字段对应关系，以及生产编号主键规则，见 **[DATA_CONTRACT.md](DATA_CONTRACT.md)**。

注意：企业原始《技术工时统计》等多表头文件尚不能一键无损导入。尤其是工艺工时单位（分钟/小时）必须由企业确认后转换，系统不会自行猜测。

## 测试

```bash
python -I -X utf8 tests/run_tests.py
```

当前共 **40 项自动化测试**，覆盖：

- 初始排产和 Excel 导入/导出；
- 工序、设备、人员、技能、停机、漏排和延期校验；
- 紧急插单、固定已开工任务、设备故障、人员停机；
- 中文表头、生产编号和真实技能等级；
- 原有延期与变化记录的误报回归；
- 周负荷跨周分摊、产能状态、未计入工序统计和接单试算摘要。

可选的 Streamlit 界面冒烟检查：

```bash
python -I -X utf8 tests/check_app.py
```

完整 UI 场景验收：

```bash
python -I -X utf8 tests/check_scenarios.py
```

该脚本覆盖普通排产、紧急插单、设备故障、撤销、非法故障区间、Excel 导出、周负荷和接单试算，并会校验、删除本次新生成的导出文件。它与当前“12 张订单、56 条排产任务”的示例数据绑定；调整示例规模时，需要同步修改脚本中的数量断言。

## 代码结构

| 文件 | 职责 |
|---|---|
| `app.py` | Streamlit 页面、表格、甘特图、周负荷、接单试算、表单和导出 |
| `data_loader.py` | 标准 Excel 读取、必要字段检查、Excel 结果导出 |
| `scheduler.py` | 备用初始排产器 |
| `validator.py` | 排产约束校验、延期分析、企业数据索引 |
| `replan.py` | 紧急插单、设备故障重排、变化报告 |
| `workload.py` | 周 × 设备类别负荷/产能统计、未计入工序计数和试算摘要 |
| `demo_scenarios.py` | 三个后端演示场景并生成 JSON/CSV |
| `tests/check_scenarios.py` | 可重复执行的完整 UI 场景验收 |
| `data/demo_data.xlsx` | 脱敏示例数据 |
| `data/import_template.xlsx` | 标准导入模板 |

## 统一接口

```python
data = load_data("data/import_template.xlsx")
schedule = generate_schedule(data, {"schedule_start": "2026-12-17T07:00:00"})
issues = validate_schedule(schedule, data)

result = replan_schedule(
    schedule,
    {
        "type": "machine_failure",
        "machine_id": "M10",
        "start_time": "2026-12-17T08:30:00",
        "end_time": "2026-12-17T12:00:00",
    },
    data,
    {"replan_time": "2026-12-17T07:00:00"},
)
```

`ReplanResult` 本身是新排产行列表，并提供 `success`、`issues`、`unassigned`、`changes`、`new_late_orders` 和 `to_dict()`。

周负荷统计可直接调用：

```python
from workload import build_weekly_load, count_excluded_operations

load_rows = build_weekly_load(schedule, data, weekly_hours_per_machine=120)
excluded = count_excluded_operations(schedule)
```

`weekly_hours_per_machine=0` 时只统计负荷，不计算负荷率；返回值按周和设备类别列出负荷工时、设备数、产能工时、负荷率、超载工时和状态。

## 当前限制

为保证先跑通完整流程，以下内容尚未实现或仍需联调：

- 贪心排产不是全局最优算法，不包含遗传算法、CP-SAT 等复杂优化；
- 默认设备连续可用，尚未完整接入两班倒、日历和节假日；明确停机区间已支持；
- 已有粗粒度“周 × 设备类别”负荷和接单试算：负荷按任务起止的自然时长跨周分摊，周产能由使用者填写，默认 120 小时/台·周（20 小时/天 × 6 天）仅为可修改的演示口径，不是企业正式日历；
- 负荷按 `machines.machine_group` 的原始字符串分组，组合类别不拆分、不与其他类别合并；未安排或时间无效的任务不计入负荷，页面会提示其数量；
- 尚未实现现场报工、进度追溯、检验实测尺寸和三年留痕；
- 尚未实现批次拆分、多工艺路线择优、外协、登录权限和真实 ERP/MES 接口；
- 尚未用完整企业真实数据做性能和准确性验收。

## 后续对接

- 刘的 `scheduler.py` / `data_loader.py` 提交后，可替换本仓库的备用实现，并复用现有 `validator.py`；
- 谷的页面与示例数据已合并，后续视觉和交互改进直接在 `app.py` 上进行，并保留当前测试与 UI 场景作为回归基线；
- 合并前先统一 `order_id`（建议使用唯一生产编号）、工时单位、设备类别和人员技能映射。

## Java/MySQL 实现（`java-aps/`）

`java-aps/` 是独立的机加排产正式 MVP，采用 Java 21、Spring Boot、MyBatis、MySQL 和原生 JavaScript，比赛功能与验收以 PC 浏览器为主，包含工序级报工、多批次与拆分、排产校验和版本比较、发布基线、异常处理、岗位权限、Excel 导入和审计。

```bat
cd java-aps
copy .env.example .env
rem 编辑 .env，设置两个不同的强数据库密码
ops\docker\build.cmd
ops\docker\up.cmd
```

启动后访问 `http://127.0.0.1:8080/login.html`。默认虚拟账号和密码见 `java-aps/README.md`，用于演示；正式或多人环境使用前必须修改。完整备份恢复、离线镜像、内网和现场验收说明见 `java-aps/docs/`。

该实现使用自己的 `yimu_aps` 数据库和容器，不读取 Python 目录中的 Excel 数据，也尚未与 Streamlit 页面或 Python 排产模块互通。比赛演示时应明确选择哪一套作为主演示流程；若要合并为一个系统，还需另行约定统一订单、生产编号、工序、设备和人员接口。
