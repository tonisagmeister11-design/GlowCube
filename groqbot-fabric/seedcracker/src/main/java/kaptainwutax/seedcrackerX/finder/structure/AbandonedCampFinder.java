package kaptainwutax.seedcrackerX.finder.structure;

import com.seedfinding.mcfeature.structure.RegionStructure;
import kaptainwutax.seedcrackerX.Features;
import kaptainwutax.seedcrackerX.SeedCracker;
import kaptainwutax.seedcrackerX.cracker.DataAddedEvent;
import kaptainwutax.seedcrackerX.finder.Finder;
import kaptainwutax.seedcrackerX.render.Cuboid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Finder for the Abandoned Camp added in 26.x (written for the 26.4 port).
 *
 * The camp is a jigsaw structure whose start piece is a tent from
 * {@code abandoned_camp/tent/<biome>}. Jigsaw starts are placed with their template origin
 * exactly at the start chunk's minimum block corner, rotated around that corner; only the
 * height is projected to the surface. Every tent contains a barrel or a chest, so we look for
 * those, try every tent template in every rotation, and accept a match whose origin lands
 * on a chunk corner. That corner is the structure's start chunk. (Some tents have a chest instead of a barrel.)
 */
public class AbandonedCampFinder extends Finder {

    private static final String[] BIOMES = {
            "bamboo_jungle", "birch_forest", "cherry_grove", "dappled_forest", "flower_forest", "forest",
            "meadow", "old_growth_birch_forest", "old_growth_pine_taiga", "old_growth_spruce_taiga",
            "pale_garden", "savanna", "snowy_taiga", "sparse_jungle", "swamp", "taiga", "windswept_forest",
            "wooded_badlands"
    };
    private static final float MIN_MATCH = 0.8F;

    private record Entry(BlockPos pos, Block block) {}
    /** anchors: the barrels and chests of the tent (every tent has at least one). */
    private record Template(String name, Vec3i size, List<Entry> anchors, List<Entry> blocks) {}

    private static volatile List<Template> TEMPLATES;

    public AbandonedCampFinder(Level world, ChunkPos chunkPos) {
        super(world, chunkPos);
    }

    public static List<Finder> create(Level world, ChunkPos chunkPos) {
        List<Finder> finders = new ArrayList<>();
        finders.add(new AbandonedCampFinder(world, chunkPos));
        return finders;
    }

    private static List<Template> templates() {
        List<Template> t = TEMPLATES;
        if (t != null) return t;
        synchronized (AbandonedCampFinder.class) {
            if (TEMPLATES != null) return TEMPLATES;
            List<Template> list = new ArrayList<>();
            for (String biome : BIOMES) {
                for (int i = 1; i <= 16; i++) {
                    String path = "/data/minecraft/structure/abandoned_camp/tent/" + biome + "/tent_" + biome + "_" + i + ".nbt";
                    try (InputStream in = Block.class.getResourceAsStream(path)) {
                        if (in == null) continue;
                        Template tpl = parse(biome + "_" + i, NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap()));
                        if (tpl != null) list.add(tpl);
                    } catch (Exception e) {
                        SeedCracker.LOGGER.warn("Could not read camp template {}", path, e);
                    }
                }
            }
            SeedCracker.LOGGER.info("Loaded {} abandoned camp tent templates", list.size());
            TEMPLATES = list;
            return list;
        }
    }

    private static Block blockOf(String id) {
        int bracket = id.indexOf('[');
        if (bracket >= 0) id = id.substring(0, bracket);
        return BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
    }

    private static Template parse(String name, CompoundTag tag) {
        ListTag sizeTag = tag.getListOrEmpty("size");
        Vec3i size = new Vec3i(sizeTag.getIntOr(0, 0), sizeTag.getIntOr(1, 0), sizeTag.getIntOr(2, 0));
        ListTag paletteTag = tag.getListOrEmpty("palette");
        if (paletteTag.isEmpty()) {
            ListTag palettes = tag.getListOrEmpty("palettes");
            if (!palettes.isEmpty()) paletteTag = palettes.getListOrEmpty(0);
        }
        Block[] palette = new Block[paletteTag.size()];
        for (int i = 0; i < palette.length; i++) {
            CompoundTag p = paletteTag.getCompoundOrEmpty(i);
            String id = p.getStringOr("Name", p.getStringOr("id", "minecraft:air"));
            palette[i] = blockOf(id);
        }
        List<Entry> blocks = new ArrayList<>();
        List<Entry> anchors = new ArrayList<>();
        ListTag blockTag = tag.getListOrEmpty("blocks");
        for (int i = 0; i < blockTag.size(); i++) {
            CompoundTag b = blockTag.getCompoundOrEmpty(i);
            int state = b.getIntOr("state", -1);
            if (state < 0 || state >= palette.length) continue;
            ListTag pos = b.getListOrEmpty("pos");
            BlockPos p = new BlockPos(pos.getIntOr(0, 0), pos.getIntOr(1, 0), pos.getIntOr(2, 0));
            Block block = palette[state];
            if (block == Blocks.JIGSAW) {
                block = blockOf(b.getCompoundOrEmpty("nbt").getStringOr("final_state", "minecraft:air"));
            }
            if (block == Blocks.AIR || block == Blocks.STRUCTURE_VOID || block == Blocks.CAVE_AIR) continue;
            if (isAnchor(block)) anchors.add(new Entry(p, block));
            blocks.add(new Entry(p, block));
        }
        if (anchors.isEmpty() || blocks.size() < 20) return null;
        return new Template(name, size, anchors, blocks);
    }

    private static boolean isAnchor(Block block) {
        return block == Blocks.BARREL || block == Blocks.CHEST;
    }

    @Override
    public List<BlockPos> findInChunk() {
        List<BlockPos> result = new ArrayList<>();
        ChunkAccess chunk = this.world.getChunkSource().getChunk(this.chunkPos.x(), this.chunkPos.z(), ChunkStatus.FULL, false);
        if (chunk == null) return result;

        List<BlockPos> barrels = new ArrayList<>();
        LevelChunkSection[] sections = chunk.getSections();
        for (int s = 0; s < sections.length; s++) {
            LevelChunkSection section = sections[s];
            if (section == null || section.hasOnlyAir() || !section.getStates().maybeHas(st -> isAnchor(st.getBlock()))) continue;
            int baseY = chunk.getSectionYFromSectionIndex(s) << 4;
            for (int x = 0; x < 16; x++) for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) {
                if (isAnchor(section.getBlockState(x, y, z).getBlock())) {
                    barrels.add(new BlockPos(this.chunkPos.getMinBlockX() + x, baseY + y, this.chunkPos.getMinBlockZ() + z));
                }
            }
        }
        if (barrels.isEmpty()) return result;

        for (BlockPos barrel : barrels) {
            Block anchorBlock = this.world.getBlockState(barrel).getBlock();
            for (Template tpl : templates()) {
                for (Entry anchor : tpl.anchors()) {
                if (anchor.block() != anchorBlock) continue;
                for (Rotation rotation : Rotation.values()) {
                    BlockPos origin = barrel.subtract(anchor.pos().rotate(rotation));
                    if ((origin.getX() & 15) != 0 || (origin.getZ() & 15) != 0) continue;
                    if (result.contains(origin) || !matches(tpl, origin, rotation)) continue;

                    ChunkPos start = new ChunkPos(origin.getX() >> 4, origin.getZ() >> 4);
                    RegionStructure.Data<?> data = Features.ABANDONED_CAMP.at(start.x(), start.z());
                    if (SeedCracker.get().getDataStorage().addBaseData(data, DataAddedEvent.POKE_LIFTING)) {
                        this.cuboids.add(new Cuboid(barrel, ARGB.color(139, 90, 43)));
                        this.cuboids.add(new Cuboid(origin, ARGB.color(139, 90, 43)));
                    }
                    result.add(origin);
                }
                }
            }
        }
        return result;
    }

    private boolean matches(Template tpl, BlockPos origin, Rotation rotation) {
        int ok = 0, checked = 0;
        int allowedMisses = (int) (tpl.blocks().size() * (1 - MIN_MATCH));
        for (Entry e : tpl.blocks()) {
            BlockPos pos = origin.offset(e.pos().rotate(rotation));
            if (!this.world.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            checked++;
            BlockState state = this.world.getBlockState(pos);
            if (state.is(e.block())) ok++;
            else if (checked - ok > allowedMisses) return false;
        }
        return checked >= tpl.blocks().size() * 0.75 && ok >= checked * MIN_MATCH;
    }

    @Override
    public boolean isValidDimension(DimensionType dimension) {
        return this.isOverworld(dimension);
    }
}
