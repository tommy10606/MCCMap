package org.dynmap.bukkit.helper;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RegionPlayerNameFileTest {
    @Test void readsOnlyBukkitNameAndHandlesMissingAndBrokenData(@TempDir Path directory) throws Exception {
        var file = directory.resolve("player.dat");
        assertNull(BukkitVersionHelper.readRegionPlayerName(file));
        Files.writeString(file, "invalid");
        assertNull(BukkitVersionHelper.readRegionPlayerName(file));
        var data = new CompoundTag();
        data.putString("lastKnownName", "wrong");
        NbtIo.writeCompressed(data, file);
        assertNull(BukkitVersionHelper.readRegionPlayerName(file));
        var bukkit = new CompoundTag();
        bukkit.putString("lastKnownName", "Tommy10606");
        data.put("bukkit", bukkit);
        NbtIo.writeCompressed(data, file);
        assertEquals("Tommy10606", BukkitVersionHelper.readRegionPlayerName(file));
    }
}
