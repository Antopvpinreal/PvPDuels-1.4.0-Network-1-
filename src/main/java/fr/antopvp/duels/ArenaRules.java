package fr.antopvp.duels;

import java.util.List;
import java.util.Set;

import org.bukkit.configuration.ConfigurationSection;

record ArenaRules(Set<String> kits, boolean allKits, int maxRounds, Set<Option> enabled) {
    enum Option {
        OPEN("enabled", "Arène ouverte", true),
        BREAK("break-blocks", "Casse de blocs", false),
        PLACE("place-blocks", "Pose de blocs", false),
        PEARLS("ender-pearls", "Perles de l’Ender", true),
        POTIONS("potions", "Potions", true),
        REGEN("natural-regeneration", "Régénération naturelle", true),
        HUNGER("hunger", "Faim", true),
        FALL("fall-damage", "Dégâts de chute", true),
        FIRE("fire-damage", "Dégâts de feu et de lave", true);

        final String key;
        final String label;
        final boolean byDefault;

        Option(String key, String label, boolean byDefault) {
            this.key = key;
            this.label = label;
            this.byDefault = byDefault;
        }
    }

    static ArenaRules read(ConfigurationSection section) {
        List<String> kits = section.getStringList("rules.kits");
        var options = java.util.EnumSet.noneOf(Option.class);
        for (Option option : Option.values()) {
            if (section.getBoolean("rules." + option.key, option.byDefault)) {
                options.add(option);
            }
        }
        return new ArenaRules(Set.copyOf(kits), !section.isList("rules.kits"), Math.clamp(section.getInt("rules.max-rounds", 255), 1, 255),
                Set.copyOf(options));
    }

    boolean allows(Option option) {
        return enabled.contains(option);
    }

    boolean supports(String kit, int rounds) {
        return allows(Option.OPEN) && (allKits || kits.contains(kit)) && rounds <= maxRounds;
    }

    boolean editableTerrain() {
        return allows(Option.BREAK) || allows(Option.PLACE);
    }
}
