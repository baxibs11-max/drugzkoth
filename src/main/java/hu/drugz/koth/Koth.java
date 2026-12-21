package hu.drugz.koth;

import org.bukkit.Location;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Egy KOTH terulet es az aktualis allapota. */
public final class Koth {

    public final String name;
    public final String world;
    public final int minX, minY, minZ, maxX, maxY, maxZ;
    /** Ennyi masodpercig kell megszakitas nelkul foglalni. */
    public final int seconds;

    /** Aki most foglal, vagy null. */
    UUID capturer;
    long captureStart;
    /** A teruleten allo jatekosok abban a sorrendben, ahogy beleallak. */
    final LinkedHashSet<UUID> queue = new LinkedHashSet<>();
    /** Aki nyert, annak ki kell lepnie a teruletrol, mielott ujra foglalhat. */
    final Set<UUID> blocked = new HashSet<>();

    public Koth(String name, String world, int x1, int y1, int z1, int x2, int y2, int z2, int seconds) {
        this.name = name;
        this.world = world;
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.maxZ = Math.max(z1, z2);
        this.seconds = seconds;
    }

    public boolean contains(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) {
            return false;
        }
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }
}
