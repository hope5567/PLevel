package cn.vos.plevel.attr;

import cn.vos.plevel.config.Settings;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.function.ToIntFunction;

/**
 * 属性加成的唯一入口。
 *
 * 两条纪律：
 * 1. 只用 addTransientModifier —— 不写进玩家 NBT，崩服也不会留下重复的 modifier。
 * 2. 每次应用都「先移除同 key 再加绝对值」—— 不是增量累加，因此重登多少次都不会越叠越高。
 *
 * 只改 modifier、不改 base value，所以与 Multiverse-Inventories 这类按世界组
 * 存档血量的插件（它读写的是 base value）互不污染。
 */
public final class AttributeManager {

    private final NamespacedKey keyHealth;
    private final NamespacedKey keyAttack;

    public AttributeManager(Plugin plugin) {
        this.keyHealth = new NamespacedKey(plugin, "level_max_health");
        this.keyAttack = new NamespacedKey(plugin, "level_attack_damage");
    }

    public NamespacedKey healthKey() {
        return keyHealth;
    }

    public NamespacedKey attackKey() {
        return keyAttack;
    }

    /**
     * 应用某等级的属性加成。
     *
     * @param healDelta 本次最大生命的增量，用于升级时补给当前血量（0 表示不需要补）
     */
    public void apply(Player player, int level, Settings settings, double healDelta) {
        if (!player.isOnline() || player.isDead()) {
            return;
        }
        if (!settings.attrEnabled) {
            remove(player);
            return;
        }

        AttributeInstance hp = player.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            hp.removeModifier(keyHealth);
            double bonus = settings.healthBonus(level);
            if (bonus > 0) {
                hp.addTransientModifier(new AttributeModifier(
                        keyHealth, bonus, AttributeModifier.Operation.ADD_NUMBER));
            }
            double max = hp.getValue();
            try {
                if (player.getHealth() > max) {
                    player.setHealth(max);
                } else if (healDelta > 0 && settings.healOnLevelUp) {
                    player.setHealth(Math.min(max, player.getHealth() + healDelta));
                }
            } catch (IllegalArgumentException ignored) {
                // 极端的属性钳制情况下 setHealth 会拒绝，忽略即可，下次刷新会自愈
            }
        }

        AttributeInstance atk = player.getAttribute(Attribute.ATTACK_DAMAGE);
        if (atk != null) {
            atk.removeModifier(keyAttack);
            double bonus = settings.attackBonus(level);
            if (bonus > 0) {
                atk.addTransientModifier(new AttributeModifier(
                        keyAttack, bonus, AttributeModifier.Operation.ADD_NUMBER));
            }
        }
    }

    public void apply(Player player, int level, Settings settings) {
        apply(player, level, settings, 0.0);
    }

    /** 摘除本插件挂的所有 modifier。插件卸载或属性开关关闭时调用。 */
    public void remove(Player player) {
        AttributeInstance hp = player.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            hp.removeModifier(keyHealth);
        }
        AttributeInstance atk = player.getAttribute(Attribute.ATTACK_DAMAGE);
        if (atk != null) {
            atk.removeModifier(keyAttack);
        }
    }

    /** 配置重载后对在线玩家整体重算。 */
    public void reapplyAll(Settings settings, Iterable<? extends Player> players,
                           ToIntFunction<Player> levelLookup) {
        for (Player p : players) {
            apply(p, levelLookup.applyAsInt(p), settings);
        }
    }
}
