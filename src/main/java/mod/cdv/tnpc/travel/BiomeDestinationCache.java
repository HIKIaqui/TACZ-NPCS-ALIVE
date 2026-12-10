package mod.cdv.tnpc.travel;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import mod.cdv.tnpc.travel.BiomeDestinations.Site;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

final class BiomeDestinationCache extends SavedData {
    static final int CAPACITY = 128;
    private record Entry(Site site, long uses) {}
    private final List<Entry> entries = new ArrayList<>(CAPACITY);

    static BiomeDestinationCache get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
            new Factory<>(BiomeDestinationCache::new, BiomeDestinationCache::load), "tacznpcs_biome_destinations");
    }

    @Nullable Site first(Predicate<Site> valid) {
        for (Entry entry : entries) if (valid.test(entry.site())) return entry.site();
        return null;
    }

    void remember(Site site) {
        if (indexOf(site) >= 0) return;
        if (entries.size() == CAPACITY) {
            int victim = 0;
            for (int i = 1; i < entries.size(); i++)
                if (entries.get(i).uses() < entries.get(victim).uses()) victim = i;
            entries.set(victim, new Entry(site, 0));
        } else entries.add(new Entry(site, 0));
        setDirty();
    }

    void used(Site site) {
        remember(site);
        int index = indexOf(site);
        long previous = entries.get(index).uses();
        if (previous == Long.MAX_VALUE) return;
        entries.set(index, new Entry(site, previous + 1));
        setDirty();
    }

    private int indexOf(Site site) {
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).site().equals(site)) return i;
        return -1;
    }

    private static BiomeDestinationCache load(CompoundTag root, HolderLookup.Provider registries) {
        var cache = new BiomeDestinationCache();
        ListTag list = root.getList("entries", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), CAPACITY); i++) {
            CompoundTag raw = list.getCompound(i);
            var site = new Site(raw.getString("dimension"), raw.getString("biome"), BlockPos.of(raw.getLong("position")));
            if (!site.dimension().isBlank() && !site.biome().isBlank() && cache.indexOf(site) < 0)
                cache.entries.add(new Entry(site, Math.max(0, raw.getLong("uses"))));
        }
        return cache;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Entry entry : entries) {
            var raw = new CompoundTag();
            raw.putString("dimension", entry.site().dimension());
            raw.putString("biome", entry.site().biome());
            raw.putLong("position", entry.site().position().asLong());
            raw.putLong("uses", entry.uses());
            list.add(raw);
        }
        root.put("entries", list);
        return root;
    }
}
