package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Cheval de frise (v2.6): a spiked barricade for village gates and roads.
 *
 * - Villager soldiers, villagers (and a soldier's horse) pass straight
 *   through the stakes; their pathfinding treats it as open ground.
 * - Players collide with a 1-block-high shape and can jump over it.
 * - Monsters collide with a 1.5-block-high shape they cannot jump, and
 *   their pathfinding treats it as blocked, so they route around gaps
 *   or stop and bash it down (see ChevalBashGoal) like zombies break
 *   wooden doors. Durability lives in the block entity; the iron
 *   version has triple health. Creeper bombers may blow it up (it is a
 *   defensive work); supply crates and barracks stay excluded.
 */
public class ChevalDeFriseBlock extends BaseEntityBlock {
    /** Path malus 6: cheap enough that soldiers/villagers path through
     *  when the cheval is the way, costly enough that monsters prefer a
     *  nearby gap in the line over bashing. */
    public static final BlockPathTypes PATH_TYPE =
            BlockPathTypes.create("CHEVAL_DE_FRISE", 6.0F);

    private final int maxHealth;
    private final boolean iron;
    private final int tier; // 0 wood, 1 iron, 2 diamond (v2.8)

    private static final VoxelShape OUTLINE = Shapes.or(
            Block.box(0, 0, 5, 16, 16, 11),
            Block.box(5, 0, 0, 11, 16, 16));
    private static final VoxelShape PLAYER_SHAPE = Block.box(0, 0, 0, 16, 16, 16);
    private static final VoxelShape MONSTER_SHAPE = Block.box(0, 0, 0, 16, 24, 16);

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

    public int maxHealth() { return maxHealth; }
    public boolean isIron() { return iron; }
    public int tier() { return tier; }
    public boolean isDiamond() { return tier >= 2; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HorizontalDirectionalBlock.FACING);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,
                context.getHorizontalDirection().getOpposite());
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ChevalDeFriseBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        // Self-register every tick (same-position block replacement safety,
        // same pattern as supply crate / barracks / arrow tower).
        return createTickerHelper(type, com.teo.villagersoldiers.VillagerSoldiers.CHEVAL_BE.get(),
                (lvl, pos, st, be) -> ChevalDeFriseBlockEntity.REGISTRY.add(GlobalPos.of(lvl.dimension(), pos)));
    }

    static boolean passesThrough(@Nullable Entity entity) {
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
    public BlockPathTypes getBlockPathType(BlockState state, BlockGetter level, BlockPos pos,
                                     @Nullable net.minecraft.world.entity.Mob entity) {
        // WalkNodeEvaluator queries path types with a null mob, so this
        // cannot distinguish friend from foe; the malus-6 custom type is
        // the compromise (see PATH_TYPE). Monsters that do path here are
        // stopped physically by the tall collision shape, then
        // ChevalBashGoal takes over.
        return PATH_TYPE;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        // Empty-hand right-click reports remaining durability; holding an
        // item (e.g. placing the next cheval in the line) passes through.
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level.isClientSide
                && level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity cheval) {
            player.displayClientMessage(Component.translatable(
                    "message.villagersoldiers.cheval_health",
                    cheval.health(), cheval.maxHealth()), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
