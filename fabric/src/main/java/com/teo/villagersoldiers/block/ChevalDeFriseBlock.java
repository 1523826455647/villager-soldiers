package com.teo.villagersoldiers.block;

import com.mojang.serialization.MapCodec;
import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Cheval de frise: a spiked barricade for village gates and roads.
 *
 * - Villager soldiers, villagers (and a soldier's horse) pass straight
 *   through the stakes.
 * - Players collide with a 1-block-high shape and can jump over it.
 * - Monsters collide with a 1.5-block-high shape they cannot jump, so
 *   they route around gaps or stop and bash it down (ChevalBashGoal)
 *   like zombies break wooden doors. Durability lives in the block
 *   entity: wood 50, iron 150. Creeper bombers may blow it up (it is a
 *   defensive work); supply crates and barracks stay excluded.
 */
public class ChevalDeFriseBlock extends BaseEntityBlock {
    // NOTE: simpleCodec uses the (Properties) ctor, so a codec round-trip
    // would lose the iron flag; only affects command/data serialization,
    // not placed blocks (the registered block instance carries the flag).
    public static final MapCodec<ChevalDeFriseBlock> CODEC = simpleCodec(ChevalDeFriseBlock::new);

    public static final int WOOD_HEALTH = 50;
    public static final int IRON_HEALTH = 150;
    public static final int DIAMOND_HEALTH = 450; // v2.8

    private final int maxHealth;
    private final boolean iron;
    private final int tier; // 0 wood, 1 iron, 2 diamond (v2.8)

    private static final VoxelShape OUTLINE = Shapes.or(
            Block.box(0, 0, 5, 16, 16, 11),
            Block.box(5, 0, 0, 11, 16, 16));
    private static final VoxelShape PLAYER_SHAPE = Block.box(0, 0, 0, 16, 16, 16);
    private static final VoxelShape MONSTER_SHAPE = Block.box(0, 0, 0, 16, 24, 16);

    /** Contract ctor: durability derived from the iron flag (50 / 150). */
    public ChevalDeFriseBlock(Properties props, boolean iron) {
        this(props, iron ? IRON_HEALTH : WOOD_HEALTH, iron);
    }

    public ChevalDeFriseBlock(boolean iron) {
        this(defaultProperties(iron), iron);
    }

    /** Forge-style ctor with explicit durability. */
    public ChevalDeFriseBlock(Properties props, int maxHealth, boolean iron) {
        this(props, maxHealth, iron ? 1 : 0);
    }

    public ChevalDeFriseBlock(Properties props, int maxHealth, int tier) {
        super(props);
        this.maxHealth = maxHealth;
        this.tier = tier;
        this.iron = tier >= 1;
        registerDefaultState(stateDefinition.any().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH));
    }

    /** Wooden cheval (also the codec ctor). */
    public ChevalDeFriseBlock(Properties props) {
        this(props, false);
    }

    public ChevalDeFriseBlock() {
        this(false);
    }

    private static Properties defaultProperties(boolean iron) {
        return iron
                ? Properties.of().mapColor(MapColor.METAL).strength(3.5f).sound(SoundType.METAL).noOcclusion()
                : Properties.of().mapColor(MapColor.WOOD).strength(2.0f).sound(SoundType.WOOD).noOcclusion();
    }

    @Override protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }

    public int maxHealth() { return maxHealth; }
    public int getMaxHealth() { return maxHealth; }
    public boolean isIron() { return iron; }
    public int tier() { return tier; }
    public boolean isDiamond() { return tier >= 2; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HorizontalDirectionalBlock.FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,
                context.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ChevalDeFriseBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        // Self-register every tick (same-position block replacement safety,
        // same pattern as supply crate / barracks / arrow tower).
        return createTickerHelper(type, Reg.CHEVAL_BE,
                (lvl, pos, st, be) -> ChevalDeFriseBlockEntity.REGISTRY.add(GlobalPos.of(lvl.dimension(), pos)));
    }

    public static boolean passesThrough(Entity entity) {
        if (entity instanceof VillagerSoldierEntity) return true;
        if (entity instanceof AbstractVillager) return true;
        // A cavalryman's horse goes through with its rider.
        if (entity instanceof AbstractHorse horse
                && horse.getControllingPassenger() instanceof VillagerSoldierEntity) return true;
        return false;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return OUTLINE;
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Entity entity = context instanceof EntityCollisionContext ecc ? ecc.getEntity() : null;
        if (passesThrough(entity)) return Shapes.empty();
        if (entity instanceof Player) return PLAYER_SHAPE;
        // No entity context (pathfinding floor checks, ray traces): report
        // the 1-block shape so friendly pathfinding is not rejected by the
        // 1.5-block monster shape. Real monster movement always carries
        // the monster as context and gets the tall shape.
        if (entity == null) return PLAYER_SHAPE;
        return MONSTER_SHAPE;
    }

    @Override
    public boolean isPathfindable(BlockState state, PathComputationType pathComputationType) {
        // Forge used a custom malus-6 path type (no vanilla equivalent):
        // pathfinding treats the cheval as passable, soldiers/villagers
        // walk through, and monsters that path here are stopped physically
        // by the tall collision shape, then ChevalBashGoal takes over.
        return true;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        // Empty-hand right-click reports remaining durability; holding an
        // item (e.g. placing the next cheval in the line) passes through.
        // useWithoutItem carries no hand, so the main hand is checked.
        if (!player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
        if (!level.isClientSide
                && level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity cheval) {
            player.displayClientMessage(Component.translatable(
                    "message.villagersoldiers.cheval_health",
                    cheval.getDurability(), cheval.getMaxDurability()), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
