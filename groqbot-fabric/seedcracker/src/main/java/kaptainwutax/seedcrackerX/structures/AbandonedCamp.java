package kaptainwutax.seedcrackerX.structures;

import com.seedfinding.mcbiome.biome.Biome;
import com.seedfinding.mccore.state.Dimension;
import com.seedfinding.mccore.version.MCVersion;
import com.seedfinding.mccore.version.VersionMap;
import com.seedfinding.mcfeature.structure.RegionStructure;
import com.seedfinding.mcfeature.structure.UniformStructure;

/**
 * Abandoned Camp (new in 26.x): structure_set "abandoned_camp", random_spread,
 * spacing 37, separation 8, salt 91231127 (read from the 26.4 data pack).
 */
public class AbandonedCamp extends UniformStructure<AbandonedCamp> {

    public static final VersionMap<Config> CONFIGS = new VersionMap<Config>()
            .add(MCVersion.v1_21, new Config(37, 8, 91231127));

    public AbandonedCamp(MCVersion version) {
        this(CONFIGS.getAsOf(version), version);
    }

    public AbandonedCamp(RegionStructure.Config config, MCVersion version) {
        super(config, version);
    }

    @Override
    public String getName() {
        return name();
    }

    public static String name() {
        return "abandoned_camp";
    }

    @Override
    public Dimension getValidDimension() {
        return Dimension.OVERWORLD;
    }

    @Override
    public boolean isValidBiome(Biome biome) {
        // The biome tags (forests, taigas, jungles, pale garden, dappled forest ...) are newer
        // than the biome library; the finder only reports camps it has actually seen.
        return true;
    }
}
