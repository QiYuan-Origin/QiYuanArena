package cn.qiyuan.arena;

import java.util.List;
import java.util.Locale;

/** Only the children of the 1.8 picker use legacy combat, including its own Bed Wars queues. */
final class LegacyKits {
    static final String CLASSIC="legacy", UHC="legacy-uhc", POT="legacy-pot";
    static final List<String> ALL=List.of(CLASSIC,UHC,POT,BedWars.LEGACY,BedWars.LEGACY_ITEMS);
    private LegacyKits() {}

    static boolean contains(String key){return key!=null&&ALL.contains(key);}
    static boolean uhc(String key){return "uhc".equals(key)||UHC.equals(key);}
    static boolean active(Room room){
        return room!=null&&room.matchMode>=0&&room.matchMode<=2&&contains(room.matchKey)
                &&(!BedWars.kit(room.matchKey)||room.matchMode!=2);
    }
    static boolean picker(String raw){
        return raw!=null&&switch(raw.toLowerCase(Locale.ROOT)){
            case "legacy","1.8","1.8pvp" -> true;
            default -> false;
        };
    }
    static String normalize(String raw){
        if(picker(raw)||"legacy-classic".equalsIgnoreCase(raw))return CLASSIC;
        return raw;
    }
    static String parent(String key){
        return contains(key)?CLASSIC:Loadouts.flash(key)?"flash":key;
    }
    static String path(String key){
        return contains(key)?"legacy-options."+key:
                Loadouts.flash(key)?"flash-options."+Loadouts.flashId(key):"kits."+key;
    }
}
