# 进服验收清单

服务器已启动，插件已加载。以下步骤按顺序做，每步都写了预期结果，
任何一步不符合就是有问题，把当时的 `logs/latest.log` 对应行发出来。

## 一、基础数据

1. 进服后执行 `/plv info`
   预期：`等级 1/50  经验 0/60  0.0%`

2. 执行 `/plv addxp <你的名字> 500`
   预期：连升数级，每级一条 `升级！Lv.N (+X 生命 / +Y 攻击)` 提示

3. 再执行 `/plv info`
   预期：等级与经验一致，进度百分比合理

## 二、属性生效

4. 按 F3 看血量上限，或执行 `/attribute @s minecraft:max_health get`
   预期：基础 20 + 每级 2 点，例如 5 级是 28

5. 执行 `/attribute @s minecraft:max_health get` 后检查来源
   预期：只有一个 `plevel:level_max_health`，不应出现多个同名前缀的修饰符

6. 攻击力：`/attribute @s minecraft:attack_damage get`
   预期：基础 2 + 每级 0.5

## 三、重登不叠加（最关键的一条）

7. 退出服务器再进，重复 3 次
   预期：每次进服后血量上限都一样，不会越进越高

8. 跨世界验证：从主世界传送到主城，再传回来
   预期：血量上限不变，不会掉血或回满

## 四、击杀经验与防刷

9. 找一只自然生成的僵尸打死
   预期：获得 5 点经验（`/plv info` 能看到增长）

10. 找刷怪笼刷出来的僵尸打死
    预期：不给经验

11. 原地不动挂机 3 分钟以上，再杀怪
    预期：不给经验，动一下之后恢复

## 五、等级解锁

12. 升到 5 级时
    预期：收到「等级达到 5 级，已解锁 一级通行权限」提示

13. 执行 `/lp user <你的名字> permission check plevel.tier.1`
    预期：返回 true

## 六、变量与其他插件

14. 执行 `/papi parse me %plevel_level%`
    预期：返回当前等级数字

15. 执行 `/papi parse me %plevel_progress%`
    预期：返回百分比，如 `42.5`

## 七、存档

16. 退出服务器，检查 `plugins/PLevel/plevel.db` 文件是否存在
    预期：文件存在，且用 SQLite 工具能看到 `plevel_players` 表里有你的一条记录

17. 重启服务器后再进服
    预期：等级、经验、属性全部恢复

## 自定义怪与副本 Boss 怎么配

给怪打标签，不需要写代码：

```
/data merge entity @n[limit=1] {BukkitValues:{"plevel:mob-id":"dungeon:boss_01"}}
```

然后在 `config.yml` 的 `kill-xp.custom` 里配：

```yaml
  custom:
    "dungeon:boss_01": 500
```

也可以直接给经验值，跳过查表：

```
/data merge entity @n[limit=1] {BukkitValues:{"plevel:xp":250}}
```
