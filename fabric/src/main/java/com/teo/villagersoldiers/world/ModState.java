package com.teo.villagersoldiers.world;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent invasion / garrison state (SavedData), replacing the static
 * fields that used to live in {@code event.ModEvents} so an active invasion,
 * the banner challenge counter and finished village garrisons survive a
 * server restart.
 *
 * <p>Stored once per world in the overworld's data storage under
 * {@code "villagersoldiers_state"}; {@link #get(ServerLevel)} may be called
 * with a level of any dimension and always returns that same instance.
 *
 * <p>All fields are public and mutated directly by ModEvents; call
 * {@link #markDirty()} after any change that must reach disk. Mutating the
 * collections ({@link #garrisonDone}, {@link #waveMembers}) also requires a
 * {@code markDirty()} call.
 */
public final class ModState extends SavedData {

    private static final String STORAGE_NAME = "villagersoldiers_state";

    private static final Factory<ModState> FACTORY =
            new Factory<>(ModState::new, (tag, provider) -> load(tag), null);

    /** Keys of villages whose natural garrison has already been spawned. */
    public final Set<String> garrisonDone = new HashSet<>();

    /** Garrison records (v3.1.0 replenishment): key -> "cx,cy,cz,swords,archers,patrols,healers,lastReplenish". */
    public final Map<String, String> garrisonRecords = new HashMap<>();

    /** Whether an undead invasion is currently running. */
    public boolean invasionActive;
    /**
     * Dimension id of the invasion level (e.g. {@code "minecraft:overworld"},
     * from {@code level.dimension().location().toString()}), so the level can
     * be re-resolved after a restart. Empty when no invasion has run.
     */
    public String invasionDim = "";
    /** Center of the invaded village. */
    public BlockPos invasionCenter = BlockPos.ZERO;
    /** Difficulty tier of the current invasion (grows per banner use). */
    public int invasionChallenge;
    /** Living soldiers counted when the invasion started (scaling input). */
    public int soldiersAtStart;
    /** Villagers counted when the invasion started (scaling input). */
    public int villagersAtStart;
    /** Current wave, 0-based. */
    public int waveIndex;
    /** Total mobs spawned in the current wave (for boss bar progress). */
    public int waveInitialCount;
    /** Game time when the next wave spawns (0 = currently fighting). */
    public long restUntil;
    /** Game time when the current invasion started. */
    public long invasionStartTime;
    /** UUIDs of the current wave's surviving members. */
    public final List<UUID> waveMembers = new ArrayList<>();
    /** Day index of the last blood-moon invasion (-1 = never). */
    public long lastInvasionDay = -1;
    /** Day index the blood-moon warning was last shown (-1 = never). */
    public long warnedDay = -1;
    /** How many banner challenges have been started (drives difficulty). */
    public int bannerChallengeCount;

    public ModState() {
    }

    /** The world's single state instance, created on first use. */
    public static ModState get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage()
                .computeIfAbsent(FACTORY, STORAGE_NAME);
    }

    /** Flag the state for writing on the next world save. */
    public void markDirty() {
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag garrisons = new ListTag();
        for (String key : garrisonDone) {
            garrisons.add(StringTag.valueOf(key));
        }
        tag.put("garrisonDone", garrisons);
        ListTag recs = new ListTag();
        garrisonRecords.forEach((k, v) -> {
            CompoundTag c = new CompoundTag();
            c.putString("Key", k); c.putString("Val", v); recs.add(c);
        });
        tag.put("garrisonRecords", recs);

        tag.putBoolean("invasionActive", invasionActive);
        tag.putString("invasionDim", invasionDim == null ? "" : invasionDim);
        tag.putLong("invasionCenter",
                (invasionCenter == null ? BlockPos.ZERO : invasionCenter).asLong());
        tag.putInt("invasionChallenge", invasionChallenge);
        tag.putInt("soldiersAtStart", soldiersAtStart);
        tag.putInt("villagersAtStart", villagersAtStart);
        tag.putInt("waveIndex", waveIndex);
        tag.putInt("waveInitialCount", waveInitialCount);
        tag.putLong("restUntil", restUntil);
        tag.putLong("invasionStartTime", invasionStartTime);

        ListTag members = new ListTag();
        for (UUID uuid : waveMembers) {
            members.add(StringTag.valueOf(uuid.toString()));
        }
        tag.put("waveMembers", members);

        tag.putLong("lastInvasionDay", lastInvasionDay);
        tag.putLong("warnedDay", warnedDay);
        tag.putInt("bannerChallengeCount", bannerChallengeCount);
        return tag;
    }

    /** Tolerant load: missing or malformed entries fall back to defaults. */
    private static ModState load(CompoundTag tag) {
        ModState state = new ModState();

        ListTag garrisons = tag.getList("garrisonDone", Tag.TAG_STRING);
        for (int i = 0; i < garrisons.size(); i++) {
            state.garrisonDone.add(garrisons.getString(i));
        }

        ListTag recs = tag.getList("garrisonRecords", Tag.TAG_COMPOUND);
        for (int i = 0; i < recs.size(); i++) {
            CompoundTag c = recs.getCompound(i);
            state.garrisonRecords.put(c.getString("Key"), c.getString("Val"));
        }
        state.invasionActive = tag.getBoolean("invasionActive");
        state.invasionDim = tag.getString("invasionDim");
        state.invasionCenter = tag.contains("invasionCenter", Tag.TAG_LONG)
                ? BlockPos.of(tag.getLong("invasionCenter"))
                : BlockPos.ZERO;
        state.invasionChallenge = tag.getInt("invasionChallenge");
        state.soldiersAtStart = tag.getInt("soldiersAtStart");
        state.villagersAtStart = tag.getInt("villagersAtStart");
        state.waveIndex = tag.getInt("waveIndex");
        state.restUntil = tag.getLong("restUntil");
        state.invasionStartTime = tag.getLong("invasionStartTime");

        ListTag members = tag.getList("waveMembers", Tag.TAG_STRING);
        for (int i = 0; i < members.size(); i++) {
            try {
                state.waveMembers.add(UUID.fromString(members.getString(i)));
            } catch (IllegalArgumentException ignored) {
                // Skip malformed UUIDs rather than failing the whole load.
            }
        }
        state.waveInitialCount = tag.contains("waveInitialCount", Tag.TAG_INT)
                ? Math.max(1, tag.getInt("waveInitialCount"))
                : Math.max(1, state.waveMembers.size());

        state.lastInvasionDay = tag.contains("lastInvasionDay", Tag.TAG_LONG)
                ? tag.getLong("lastInvasionDay") : -1;
        state.warnedDay = tag.contains("warnedDay", Tag.TAG_LONG)
                ? tag.getLong("warnedDay") : -1;
        state.bannerChallengeCount = tag.getInt("bannerChallengeCount");
        return state;
    }
}
