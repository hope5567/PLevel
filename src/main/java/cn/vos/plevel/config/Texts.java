package cn.vos.plevel.config;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * messages.yml 的只读映射。
 *
 * 单独拆一份文本文件，是为了让「改文案」这件事不需要碰数值配置，
 * 也不会因为动 config.yml 的缩进把经验曲线搞坏。
 */
public final class Texts {

    private final Map<String, String> values;
    private final Map<String, List<String>> lists;
    private final String name;
    private final String prefix;

    private Texts(Map<String, String> values, Map<String, List<String>> lists) {
        this.values = values;
        this.lists = lists;
        this.name = values.getOrDefault("name", "冒险家等级");
        this.prefix = values.getOrDefault("prefix", "<green>[%name%]</green> ");
    }

    public static Texts load(File file, Logger log) {
        Map<String, String> values = new HashMap<>();
        Map<String, List<String>> lists = new HashMap<>();

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        for (String key : cfg.getKeys(false)) {
            Object raw = cfg.get(key);
            if (raw instanceof List<?> list) {
                lists.put(key, list.stream().map(String::valueOf).toList());
            } else if (raw != null) {
                values.put(key, String.valueOf(raw));
            }
        }

        if (!values.containsKey("name")) {
            log.warning("messages.yml 缺少 name 键，使用默认名称「冒险家等级」");
        }
        return new Texts(values, lists);
    }

    /** 系统名称，用于 %name% 占位符。 */
    public String name() {
        return name;
    }

    /** 前缀，用于 <prefix> 占位符。 */
    public String prefix() {
        return prefix;
    }

    public String get(String key) {
        return values.getOrDefault(key, "");
    }

    public List<String> getList(String key) {
        return lists.getOrDefault(key, List.of());
    }
}
