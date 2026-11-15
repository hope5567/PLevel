# PLevel

Minecraft 玩家等级插件。为生存服提供类似二游的冒险等阶系统：等级、经验、属性成长、等级解锁。

## 设计原则

**插件是唯一数据源，不主动挂钩其他插件。**
核心只认识 Bukkit 原版 API 和自己的配置。对外暴露 PAPI 变量、静态 API 门面和两个自定义事件，属性、HUD、怪物等级、任务系统等一律"来读它"。这样换 HUD、换属性方案、加任务系统都不用改核心。

**属性走原版 Attribute，不依赖第三方属性插件。**
`Attribute.MAX_HEALTH` / `ATTRIBUTE.ATTACK_DAMAGE` + `AttributeModifier` 即可。只用 transient modifier（不写入玩家 NBT），每次应用前先移除同 key 再加绝对值，因此不存在重登后数值叠加的问题。

**等级数据全局单份，主键只有 UUID。**
不存进原版经验、血量或物品 PDC。与分世界背包类插件（Multiverse-Inventories）共存时，其 `MAX_HEALTH` 分享项读写的是 base value，本插件只改 modifier，两者互不影响。

## 功能

- 等级与经验，上限、曲线全部配置化（支持单一公式、逐级表、分段公式三种模式）
- 击杀生物获得经验，支持原版生物与自定义怪（PDC 标签 / CraftEngine / MythicMobs）
- 每级提升最大生命与攻击力，支持特定等级的阶段跳变
- 达到指定等级执行一组命令（授权限、开菜单、提上限）
- 防刷：刷怪笼过滤、同怪重复去重、每分钟上限、同类型窗口、AFK 判定
- 未通过 AuthMe 登录的玩家不给经验
- PAPI 变量、`/plevel addxp` 命令接口，供签到、任务等系统调用

## 环境

- Minecraft 26.3（Paper / Purpur / Leaf 分支）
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
cp dist/PLevel-1.0.0.jar "<服务器>/plugins/[等级]PLevel-1.0.0.jar"
```

重启服务端生效。

## 配置要点

配置文件为 `plugins/PLevel/config.yml`，改动后 `/plevel reload`。

经验曲线三种模式：

```yaml
xp-curve:
  mode: segments        # formula | table | segments
  fallback-formula: "60 * level"
  segments:
    - range: "1-10"
      formula: "60 * level"
```

给自定义怪配经验，推荐用 PDC 标签（不依赖任何插件 API）：

```
/data merge entity @e[limit=1,sort=nearest] {Tags:["boss"]}
```

插件读取 `plevel:mob-id`，再到 `kill-xp.custom` 表里查对应经验值。

## 命令

| 命令 | 权限 | 说明 |
|---|---|---|
| `/plevel info [玩家]` | `plevel.use` | 查看等级与经验进度 |
| `/plevel addxp <玩家> <数量>` | `plevel.admin` | 增加经验（供其他系统调用） |
| `/plevel setlevel <玩家> <等级>` | `plevel.admin` | 设置等级 |
| `/plevel setxp <玩家> <数量>` | `plevel.admin` | 设置当前等级内经验 |
| `/plevel reset <玩家>` | `plevel.admin` | 重置等级数据 |
| `/plevel top [数量]` | `plevel.use` | 等级排行榜 |
| `/plevel reload` | `plevel.admin` | 重载配置 |

## PAPI 变量

`%plevel_level%` `%plevel_xp%` `%plevel_xp_needed%` `%plevel_progress%` `%plevel_total_xp%` `%plevel_max_level%` `%plevel_is_max%`

## 许可

私有项目，未授权请勿分发。
