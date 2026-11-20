# PLevel

Minecraft 玩家等级插件。为生存服提供类似二游的冒险等阶系统：等级、经验、属性成长。

当前版本 **1.2.0**。

## 设计原则

**插件是唯一数据源，不主动挂钩其他插件。**
核心只认识 Bukkit 原版 API 和自己的配置文件。对外暴露 PAPI 变量、静态 API 门面和两个自定义事件，属性、HUD、怪物等级、任务系统等一律"来读它"。这样换 HUD、换属性方案、加任务系统都不用改核心。

**属性走原版 Attribute，不依赖第三方属性插件。**
`Attribute.MAX_HEALTH` / `ATTRIBUTE.ATTACK_DAMAGE` + `AttributeModifier` 即可。只用 transient modifier（不写入玩家 NBT），每次应用前先移除同 key 再加绝对值，因此不存在重登后数值叠加的问题。

**等级数据全局单份，主键只有 UUID。**
不存进原版经验、血量或物品 PDC。与分世界背包类插件（Multiverse-Inventories）共存时，其 `MAX_HEALTH` 分享项读写的是 base value，本插件只改 modifier，两者互不影响。

**世界等级是服务器级刻度，怪物等级由它派生。**
参照原神的养成节奏：玩家整体变强 → 世界等级提升 → 野外怪物变强。世界等级只存一份，落在 `plevel_meta`，默认只升不降；怪物在生成瞬间按当前区间随机定级，把等级写进自己的 PDC，一生只定一次。

**所有面向玩家的文字都在 `messages.yml` 里。**
代码中只出现键名，不出现任何字面量。改文案不需要重新编译。

## 功能

- 等级与经验，上限与曲线全部配置化（公式 / 逐级表 / 分段三种模式）
- 世界等级：按在线玩家等级统计推导（中位数 / 平均 / 最高），默认只升不降，支持手动锁定
- 野外怪物按世界等级定级：属性与击杀经验同步放大，头顶显示等级，村民与已驯服生物自动跳过
- 击杀生物获得经验，支持原版生物与自定义怪（PDC 标签 / CraftEngine / MythicMobs）
- 挖矿与钓鱼获得经验，挖矿自动识别「玩家自己放下的方块」不重复给
- 经验获取即时提示（动作条 / 聊天栏，可关）
- 等级进度 BossBar（可关，颜色样式可配）
- 每级提升最大生命与攻击力，支持特定等级的阶段跳变
- `/plevel stats` 查看等级带来的属性加成与当前总值
- 防刷：刷怪笼过滤、同怪重复去重、每分钟上限、同类型窗口、AFK 判定
- 未通过 AuthMe 登录的玩家不给经验
- PAPI 变量、`/plevel addxp` 命令接口，供签到、任务等系统调用
- 离线补发经验：`/plevel addxp` 对不在线的玩家同样可用，走纯数据通道
- 可自定义的系统名称与颜色（默认「冒险家等级」，绿色）

## 环境

- Minecraft 26.3（Paper / Purpur / Leaf 分支），插件 `api-version` 声明为 `1.21`，靠 Bukkit 的向下兼容加载
- Java 21 字节码（`--release 21`），运行于 Java 26
- 软依赖：PlaceholderAPI、AuthMe、CraftEngine、LuckPerms、Multiverse-Inventories

## 构建

不需要 Gradle/Maven，直接复用服务器 `libraries/` 里的 jar 作为 classpath。

```bash
./build.sh
# 或指定服务器目录
MC_SERVER=/path/to/server ./build.sh
```

产物：`dist/PLevel-<version>.jar`

## 部署

```bash
cp dist/PLevel-1.2.0.jar "<服务器>/plugins/[等级]PLevel-1.2.0.jar"
```

重启服务端生效。

## 配置文件

| 文件 | 作用 |
|---|---|
| `config.yml` | 等级上限、经验曲线、属性、世界等级、怪物等级、击杀经验、采集经验、反馈、HUD、防刷、存储 |
| `messages.yml` | 所有玩家可见文本、系统名称与前缀 |

两份都支持 `/plevel reload` 热重载（存储后端类型切换需要重启）。

### 等级上限与曲线

```yaml
settings:
  max-level: 20            # 改这里即可，经验公式会自动适配

xp-curve:
  mode: formula
  formula: "80 * level + 20 * pow(level, 1.8)"
```

默认用一条公式覆盖全部等级，好处是调整 `max-level` 时曲线自动伸缩，不会出现「分段只写到 20 级、21 级开始倒挂」。也支持 `table`（逐级写死）和 `segments`（分段公式）。

当前默认：20 级满级，总经验约 44433，约 11 小时（按每小时 4000 经验）。

### 世界等级与怪物等级

这套系统复刻原神的养成节奏：玩家整体变强 → 世界等级提升 → 野外怪物变强。

```yaml
world-level:
  enabled: true
  mode: auto              # auto 按玩家统计推导 | manual 只用 manual-level
  source: median          # median 中位数（推荐）| average 平均 | max 最高
  base: 1                 # 1 = 第一档叫 WL1；0 = 原神那种 WL0 起步
  # 门槛表：索引 0 对应 base 那一档，值是达到该档所需的最低玩家等级
  thresholds: [0, 10, 20, 30, 40, 50, 60, 70, 80, 90]
  allow-downgrade: false  # 默认只升不降

mob-level:
  min-formula: "1 + 4 * world_level"
  max-formula: "8 + 10 * world_level"
```

门槛表决定世界等级，不是除法。默认每 10 级一档，从 WL1 编号：

| 世界等级 | 所需玩家等级 | 怪物等级 |
|---|---|---|
| 1 | 0 – 9 | 5 – 18 |
| 2 | 10 – 19 | 9 – 28 |
| 3 | 20 – 29 | 13 – 38 |
| 4 | 30 – 39 | 17 – 48 |
| 5 | 40 – 49 | 21 – 58 |
| 6 | 50 – 59 | 25 – 68 |
| 7 | 60 – 69 | 29 – 78 |
| 8 | 70 – 79 | 33 – 88 |
| 9 | 80 – 89 | 37 – 98 |
| 10 | 90 – 100 | 41 – 108 |

> **两套数字是独立的。** 门槛表铺到 100 级，但玩家现在只开放到 30 级（`settings.max-level`），所以实际最高只能到 WL4。以后把 `max-level` 调高，世界等级会自动跟着放出来，不用改表。插件启动时会检查并在日志里提示当前实际可达档位。

世界等级存在 `plevel_meta` 里，跟着存档走，重启不回退。它只在两种情况变化：自动统计出的目标值高于当前值（提升并广播），或管理员用 `worldlevel set` 强制改（允许下调）。

**怪物只定一次级。** 等级在生成时算好并写进实体 PDC，区块反复加载、玩家来回走都不会重新定级，也不会让属性越叠越高。

**三条定级入口**，保证不会有漏网的怪：

| 入口 | 覆盖场景 |
|---|---|
| 生成事件（`EntitySpawnEvent`） | 新刷出来的怪，主力路径 |
| 区块加载（`ChunkLoadEvent`） | 服务器重启、玩家走向旧区域时被加载的旧怪，每 tick 限量处理 |
| 被攻击（`EntityDamageByEntityEvent`） | 前两条都没覆盖时的最后兜底 |

后两条只抬高属性上限，**不会给已经打掉血的怪回满**——否则玩家会以为遇到回血挂。

**属性缩放遵循一条公式：**

```
实际值 = 原版基础值 × min(1 + (等级 - 1) × per-level, max-multiplier)
```

基础值取实体的原版默认属性，不受其他插件先改过的数值影响。默认每级 +8% 生命、+6% 攻击、+3% 护甲，分别在 8 / 5 / 4 倍封顶。

**击杀经验也按等级放大**，公式相同（默认每级 +10%，5 倍封顶）。打高级怪不只是更难，收益也更高。

**会跳过的实体**：村民、流浪商人、盔甲架、已驯服的宠物，以及已有自定义名的怪（MythicMobs / CraftEngine / 副本 Boss，其属性由各自系统管理）。刷怪笼的怪**会**有等级，但经验仍受 `anti-farm` 那套规则限制。

命名牌格式支持 `%level%` 与 `%name%`，后者保留客户端语言的原版生物名。

> 如果服务器已经装了 LevelledMobs，请把 `mob-level.enabled` 设为 `false`。两者都会改同一批实体的基础属性，同时开会互相覆盖。

### 系统名称与文本

```yaml
# messages.yml
name: "冒险家等级"
prefix: "<green>[%name%]</green> "
```

改 `name` 一处，所有引用 `%name%` 的位置（前缀、帮助标题、属性面板）都会跟着变。文本使用 MiniMessage 语法，支持 `<green>`、`<gradient:#a:#b>`、`<bold>` 等。

### 自定义怪的经验

给怪打 PDC 标签，不需要写代码：

```
/data merge entity @n[limit=1] {BukkitValues:{"plevel:mob-id":"dungeon:boss_01"}}
```

然后在 `config.yml` 的 `kill-xp.custom` 里配对应经验：

```yaml
  custom:
    "dungeon:boss_01": 500
```

也可以直接指定经验值，跳过查表：

```
/data merge entity @n[limit=1] {BukkitValues:{"plevel:xp":250}}
```

### 采集经验

挖矿与钓鱼的收益在 `experience-sources` 下配置，只认表里列出的方块 / 物品，未列出的一律按 `default-xp`（默认 0）。

```yaml
experience-sources:
  mining:
    blocks:
      DIAMOND_ORE: 15
      ANCIENT_DEBRIS: 30
  fishing:
    base-xp: 8
    items:
      ENCHANTED_BOOK: 60
```

挖矿防刷不需要额外配置：插件记住玩家自己放下的方块，放回去再挖的一次都不给，自然生成的方块照常给经验。创造模式不参与结算。

### 经验反馈与进度条

```yaml
feedback:
  xp-gain:
    enabled: true
    channel: actionbar    # actionbar | chat | off

hud:
  bossbar:
    enabled: true
    color: GREEN          # PINK BLUE RED GREEN YELLOW PURPLE WHITE
    style: PROGRESS       # PROGRESS NOTCHED_6 NOTCHED_10 NOTCHED_12 NOTCHED_20
```

文案在 `messages.yml` 的 `xp-gain`、`bossbar`、`bossbar-max`。升级时只播升级提示，不再叠一条经验提示。

## 命令

| 命令 | 权限 | 说明 |
|---|---|---|
| `/plevel info [玩家]` | `plevel.use` | 查看等级与经验进度 |
| `/plevel stats [玩家]` | `plevel.use` | 查看等级带来的属性加成与当前总值 |
| `/plevel top [数量]` | `plevel.use` | 等级排行榜 |
| `/plevel worldlevel` | `plevel.use` | 查看世界等级与当前怪物等级区间 |
| `/plevel worldlevel set <等级>` | `plevel.admin` | 强制设置世界等级（允许下调） |
| `/plevel worldlevel recalc` | `plevel.admin` | 按在线玩家立即重算世界等级 |
| `/plevel addxp <玩家> <数量>` | `plevel.admin` | 增加经验（供其他系统调用），玩家离线也可用 |
| `/plevel setlevel <玩家> <等级>` | `plevel.admin` | 设置等级 |
| `/plevel setxp <玩家> <数量>` | `plevel.admin` | 设置当前等级内经验 |
| `/plevel reset <玩家>` | `plevel.admin` | 重置等级数据 |
| `/plevel reload` | `plevel.admin` | 重载配置 |

## PAPI 变量

`%plevel_level%` `%plevel_xp%` `%plevel_xp_needed%` `%plevel_progress%` `%plevel_total_xp%` `%plevel_max_level%` `%plevel_is_max%`

服务器级（与具体玩家无关）：

`%plevel_world_level%` `%plevel_mob_min_level%` `%plevel_mob_max_level%`

## 版本记录

- **1.2.0** 新增世界等级与怪物等级：世界等级按在线玩家等级中位数推导、持久化在 `plevel_meta`、默认只升不降；野外怪物在生成时按世界等级区间定级，属性（生命 / 攻击 / 护甲）与击杀经验按等级线性放大并封顶，头顶显示等级牌。新增 `/plevel worldlevel` 命令组与三个服务器级 PAPI 变量。
- **1.1.1** 修数据层与若干缺陷：存储访问全部收敛到单条 IO 线程（此前离线补发的同步写盘会与定时冲刷并发操作同一个 SQLite 连接）；读盘失败不再伪造 Lv.1 覆盖真实存档，改为只存活于本次会话的降级数据，并对读盘做 30 秒熔断；写盘改用快照，主线程在写盘期间的增量改动不会被提前清脏。另修 `/plevel setxp` 的成功提示（原复用 `level-set`，文案与实际改动不符）、AFK 判定的聊天事件换成 Paper `AsyncChatEvent`、方块放置记录改为按有效期定期清理并在世界卸载时回收。
- **1.1.0** 新增经验获取提示（动作条 / 聊天）、等级进度 BossBar、挖矿与钓鱼经验；`addxp` 支持离线玩家；经验发放拆出纯数据通道，离线补发与批量结算不再需要玩家在线。
- **1.0.2** 移除等级解锁功能；文本全部抽到 `messages.yml`；默认名称改为「冒险家等级」（绿色）；等级上限默认 20 并支持随时调整；新增 `/plevel stats`；降低上限时自动把越界存档压回上限。
- **1.0.0** 首个版本。

## 许可

私有项目，未授权请勿分发。
