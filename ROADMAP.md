# PLevel 路线图

> 当前版本 1.2.0。本文件记录功能规划与验收口径，完成一项勾一项。

## 规划原则

延续项目既有纪律，新增功能同样遵守三条：

1. **核心不挂钩第三方。** 只读 Bukkit 原版 API 和自己的配置。能通过 PAPI 变量或事件满足的需求，不内置。
2. **等级数据全局单份，主键只有 UUID。** 新增字段一律落在 `plevel_players` 或独立表，不散进 PDC、原版经验、物品数据。
3. **面向玩家的文字全部走 `messages.yml`。** 代码里只出现键名。

服务器形态：**单服生存**。存储用 SQLite，不做 MySQL；但存储层保持可替换，将来要上群组服时只需新增一个 `Storage` 实现。

---

## 第一轮：体验闭环 + 离线地基（已完成，1.1.0）

目标：让玩家立刻感知到等级变化，同时把「经验发放」从玩家对象上解耦，为后续离线补发、批量结算打地基。

### R1-1 离线数据接口 ✅

**问题**：`LevelManager.addXp` 强依赖 `Player`——要发消息、要改属性、要播报。导致 `PLevelApi` 自己都写明「离线补发不在本类职责内」，运营补发、跨服结算、批量活动全部做不了。

**做法**：
- 把「改数据 + 连环升级」抽成 `consumeLevelUps`（只改 level / xp），表现层统一收在 `afterLevelUp`（事件、属性、播报）。
- 新增离线入口 `grantOffline(UUID, name, amount, source)`，只落数据、写日志，**不触发两个事件**（事件契约要求真实在线玩家，不塞 null 破坏兼容）。玩家恰好在线时自动转在线路径。
- `PLevelApi` 补 `addXpOffline(OfflinePlayer)`、`addXpOffline(UUID, ...)`、`levelOf(OfflinePlayer)`（缓存未命中时同步读盘一次，读完不驻留）。
- `/plevel addxp` 支持离线玩家，只认服务器已缓存的档案，避免主线程触发 UUID 网络查询。

**验收**：离线补发后重登数据正确；在线路径行为不变；离线查询不膨胀内存。

### R1-2 经验获取提示 ✅

**问题**：杀怪得经验**完全没有反馈**，只有升级才说话。玩家感受不到「我正在积累」。

**做法**：
- `feedback.xp-gain` 只管开关与通道（`actionbar` / `chat` / `off`）；**文案在 `messages.yml` 的 `xp-gain`**，遵守「玩家可见文字全在 messages」的纪律。
- 模板支持 `%amount%`、`%source%`、`%source_label%`（中文来源名）等占位符，走 MiniMessage。
- 在线路径发放成功后调用；升级时只播升级，不再叠一条经验提示。

**配置**：
```yaml
# config.yml
feedback:
  xp-gain:
    enabled: true
    channel: actionbar

# messages.yml
xp-gain: "<gray>+<aqua>%amount%</aqua> <gray>经验</gray> <dark_gray>(%source_label%)</dark_gray>"
```

**涉及**：`feedback/XpFeedback`、`Msg`（新增 actionbar 通道）、`messages.yml`、`config.yml`、`Settings`、`LevelManager`。

**验收**：击杀生物时看到一行动作条提示；改成 `chat` 后走聊天栏；关掉后无提示；升级时不额外出现经验提示。

### R1-3 进度 BossBar ✅

**问题**：等级进度只能靠 PAPI 让别的插件画，开箱即用体验缺失。

**做法**：
- `hud.bossbar` 管开关、颜色、样式；**标题在 `messages.yml` 的 `bossbar` / `bossbar-max`**。
- 进服创建、退出摘除、加经验/升级/重载时刷新；不逐 tick 更新。标题键被删时用内置兜底文案，不出现空标题。

**配置**：
```yaml
# config.yml
hud:
  bossbar:
    enabled: true
    color: GREEN
    style: PROGRESS

# messages.yml
bossbar: "<green>%name% <yellow>Lv.%level%</yellow> <dark_gray>|</dark_gray> <aqua>%progress%%</aqua>"
bossbar-max: "<green>%name% <yellow>Lv.%level%</yellow> <dark_gray>|</dark_gray> <gold>已满级"
```

**涉及**：`hud/LevelBar`、`config.yml`、`messages.yml`、`Settings`、`ConnectionListener`、`LevelManager`、`PLevelPlugin`。

**验收**：进服即见进度条，加经验后立即变化，满级显示满条；关掉配置后不再出现；退服后不残留。

### R1-4 挖矿经验 ✅

**问题**：只有击杀能涨经验，采集型玩家拿不到任何成长。

**做法**：
- `experience-sources.mining`：开关、方块经验表、默认值。
- 监听 `BlockPlaceEvent` 与 `BlockBreakEvent`：**记住玩家自己放下的方块，放回去再挖的不给经验**。这比「同坐标时间窗」更严——不存在窗口过期后又能刷的漏洞，也不会误伤正常采矿。
- 创造模式不参与结算；未登录（装了 AuthMe）不给。

**配置**：
```yaml
experience-sources:
  mining:
    enabled: true
    default-xp: 0
    placed-block-window-seconds: 1800
    blocks:
      COAL_ORE: 2
      DIAMOND_ORE: 15
      ANCIENT_DEBRIS: 30
```

**涉及**：`listener/GatherListener`、`Settings`、`config.yml`、`build.sh`（补 guava 到 classpath）。

**验收**：挖配置内方块获得对应经验；创造模式不给；自己放下的方块挖掉不给；自然方块照常给。

### R1-5 钓鱼经验 ✅

**做法**：
- `experience-sources.fishing`：开关、基础经验、按钓获物品加成的 `Material` 表。
- 监听 `PlayerFishEvent` 的 `CAUGHT_FISH`，只算真正钓上来的。钓获实体不是物品时退回基础经验。

**配置**：
```yaml
experience-sources:
  fishing:
    enabled: true
    base-xp: 8
    items:
      TROPICAL_FISH: 5
      NAUTILUS_SHELL: 40
      ENCHANTED_BOOK: 60
```

**涉及**：`GatherListener`、`Settings`、`config.yml`。

**验收**：钓上鱼获得基础经验，钓到宝藏物品额外加成；空杆、钓到实体不给。

---

## 补一轮：世界难度（已完成，1.2.0）

原神的核心理念是「玩家整体变强，世界跟着变难」。第一版只做了玩家侧成长，
缺少对应的世界侧刻度 —— 等级涨了，野外还是那批僵尸，成长感是断的。
这一轮把世界侧补上，参考 LevelledMobs 的成熟机制，但只保留「世界等级驱动」这一条主线，
不做它那套多策略叠加的规则引擎。

### R2-1 世界等级 ✅

**做法**：
- 世界等级是服务器级刻度，存 `plevel_meta`，键 `world-level`，跟存档走。
- `mode: auto` 时按在线玩家等级统计（中位数 / 平均 / 最高）推导目标值；
  `mode: manual` 时只用配置里的固定值。
- 等级映射用**阈值表** `thresholds: [0, 10, 20, 30, 40, 50, 60, 70, 80, 90]`，
  每 10 级一档，`base: 1` 表示从 WL1 编号。早期版本用「玩家等级 ÷ 每档级数」，
  会把 20 级错算成 WL4，已废弃。
- 门槛表（铺到 100 级）与玩家等级上限（`settings.max-level`，当前 30）是两套独立数字，
  后者调高时世界等级自动放出，不需要改表。
- **默认只升不降**。人数与等级分布随时在变，跟着浮动会让同一片营地忽强忽弱，
  等级就失去意义。管理员仍可用 `worldlevel set` 强制下调。
- 在线人数不足 `min-samples` 时不重算，避免半夜两人在线就把刻度改掉。
- 定时重算（默认 300 秒）+ 命令手动触发。

**验收**：20 级玩家对应 WL1；调高玩家等级后世界等级按表提升并广播；
重启后世界等级不回退；`set` 能下调。

### R2-2 怪物等级 ✅

**做法**：
- 怪物在 `CreatureSpawnEvent` 时按当前世界等级的区间随机定级：
  `min-formula` / `max-formula`，变量只有 `world_level`。
- 等级写进实体 PDC（`plevel:mob-level`），**一生只定一次**。
  区块反复加载、玩家来回走都不会重新定级，也不会让属性越叠越高。
- 属性缩放：`实际值 = 原版基础值 × min(1 + (等级-1)×per-level, max-multiplier)`。
  基础值取实体原版默认属性，不受其他插件先改过的数值影响。
- 命名牌支持 `%level%` 与 `%name%`，后者保留客户端语言的原版生物名。
- 击杀经验按等级同步放大，公式同上。
- 跳过村民、流浪商人、盔甲架、已驯服宠物，以及已有自定义名的怪
  （MythicMobs / CraftEngine / 副本 Boss 的属性由各自系统管理）。

**默认刻度**（每 10 级一档，从 WL1 编号）：

| 世界等级 | 所需玩家等级 | 怪物等级 |
|---|---|---|
| 1 | 0–9 | 5–18 |
| 2 | 10–19 | 9–28 |
| 3 | 20–29 | 13–38 |
| 4 | 30–39 | 17–48 |
| 5 | 40–49 | 21–58 |
| 6 | 50–59 | 25–68 |
| 7 | 60–69 | 29–78 |
| 8 | 70–79 | 33–88 |
| 9 | 80–89 | 37–98 |
| 10 | 90–100 | 41–108 |

玩家等级上限当前为 30，因此实际最高到 WL4；把 `settings.max-level` 调高即可逐档放出。

**验收**：野外怪头顶显示等级；高等级怪明显更难打、给的经验更多；
村民与已驯服的狼不显示等级；`/plevel worldlevel` 显示的区间与实际生成一致。

---

## 后续轮次（未启动）

### 第二轮：玩法广度
- 统一经验来源抽象，接入在线时长、合成、交易、PVP。
- 原版经验球转换（可选开关）。
- 挖矿来源扩展到砍树、耕作。

### 第三轮：成长深度
- **属性点系统**：每级给点，玩家自行分配到生命/攻击/移速等，落独立表，仍走 `AttributeModifier`。与现有自动成长公式并存，用配置切模式。
- 里程碑奖励：指定等级执行命令列表，一次性标记。
- 等级解锁回归（配方 / 权限 / 命令）。

### 第四轮：工程能力
- 主线程校验：写操作强制主线程，异步调用明确报错而非静默出错。
- 轻量测试：表达式、曲线、升级链的纯逻辑单测。
- `/plevel migrate` 迁移命令（`migrateFrom` 已有实现，缺入口）。

---

## 明确不做

| 需求 | 理由 |
|---|---|
| 内置称号系统 | 加个 `%plevel_title%` 变量即可，称号文本与展示交给外部 |
| 内置限时倍率活动 | `PLevelXpGainEvent` 已允许外部改量，外部监听即可实现，不必进核心 |
| 复杂 HUD / 计分板 | 与 BossBar 重复，且样式需求千变万化，交给 PAPI + 外部插件 |
| MySQL 后端 | 当前单服，SQLite 足够；存储层保持可替换即可 |

## 版本策略

第一轮五项完成后已升 **1.1.0**（新增功能，向后兼容）。修复类改动走 patch 位。
1.1.1 走 patch 位修数据层；世界难度作为新增功能升 **1.2.0**。

## 进度

- 2026-11-17 第一轮五项全部完成，版本 1.1.0，待游戏内验收（见 TESTING.md）。
- 2026-11-20 版本 1.1.1：修数据层线程模型与降级策略、`setxp` 文案、AFK 聊天事件、放置记录清理。
- 2026-11-20 版本 1.2.0：世界等级与怪物等级落地，玩家侧成长与世界侧难度正式接上。
- 2026-11-21 版本 1.2.0 修订：世界等级映射由线性除法改为阈值表，20 级正确对应 WL1。数据层改动见 README 版本记录。
