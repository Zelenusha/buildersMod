package io.github.zelenusha.buildersmod.contract;

import io.github.zelenusha.buildersmod.blueprint.RoomBlueprint;
import io.github.zelenusha.buildersmod.blueprint.RoomBlueprint.WindowDestination;
import io.github.zelenusha.buildersmod.blueprint.RoomGenerator;
import io.github.zelenusha.buildersmod.blueprint.SampleRoomBlueprint;
import io.github.zelenusha.buildersmod.intro.IntroEvents;
import io.github.zelenusha.buildersmod.site.ConstructionSite;
import io.github.zelenusha.buildersmod.site.ConstructionSite.SiteDoor;
import io.github.zelenusha.buildersmod.site.SiteCorridorBlueprint;
import io.github.zelenusha.buildersmod.site.SiteCourtyardBlueprint;
import io.github.zelenusha.buildersmod.site.SiteStairBlueprint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraftforge.common.capabilities.ForgeCapabilities;

final class OfferFactory {
    private static final Set<ResourceKey<Biome>> SAND_BIOMES = Set.of(Biomes.DESERT, Biomes.BEACH, Biomes.SNOWY_BEACH,
            Biomes.RIVER, Biomes.FROZEN_RIVER, Biomes.WARM_OCEAN, Biomes.LUKEWARM_OCEAN, Biomes.DEEP_LUKEWARM_OCEAN);
    private static final Set<ResourceKey<Biome>> MONUMENT_BIOMES = Set.of(Biomes.DEEP_OCEAN, Biomes.DEEP_COLD_OCEAN,
            Biomes.DEEP_FROZEN_OCEAN, Biomes.DEEP_LUKEWARM_OCEAN);
    private static final Set<Block> GLAZING = Set.of(Blocks.GLASS, Blocks.GLASS_PANE, Blocks.WHITE_STAINED_GLASS,
            Blocks.WHITE_STAINED_GLASS_PANE, Blocks.BLUE_STAINED_GLASS, Blocks.BLUE_STAINED_GLASS_PANE);
    private static final Map<Block, WoodSource> WOOD = Map.of(
            Blocks.BIRCH_PLANKS, new WoodSource(Items.BIRCH_LOG, Set.of(Biomes.FOREST, Biomes.BIRCH_FOREST, Biomes.OLD_GROWTH_BIRCH_FOREST)),
            Blocks.SPRUCE_PLANKS, new WoodSource(Items.SPRUCE_LOG, Set.of(Biomes.TAIGA, Biomes.SNOWY_TAIGA, Biomes.GROVE,
                    Biomes.OLD_GROWTH_PINE_TAIGA, Biomes.OLD_GROWTH_SPRUCE_TAIGA)),
            Blocks.DARK_OAK_PLANKS, new WoodSource(Items.DARK_OAK_LOG, Set.of(Biomes.DARK_FOREST)),
            Blocks.JUNGLE_PLANKS, new WoodSource(Items.JUNGLE_LOG, Set.of(Biomes.JUNGLE, Biomes.SPARSE_JUNGLE, Biomes.BAMBOO_JUNGLE)),
            Blocks.ACACIA_PLANKS, new WoodSource(Items.ACACIA_LOG, Set.of(Biomes.SAVANNA, Biomes.SAVANNA_PLATEAU, Biomes.WINDSWEPT_SAVANNA)),
            Blocks.MANGROVE_PLANKS, new WoodSource(Items.MANGROVE_LOG, Set.of(Biomes.MANGROVE_SWAMP)),
            Blocks.CHERRY_PLANKS, new WoodSource(Items.CHERRY_LOG, Set.of(Biomes.CHERRY_GROVE)));

    private OfferFactory() { }

    static void fill(ServerPlayer player, ContractData data, ContractData.Account account) {
        ServerLevel site = player.server.getLevel(ConstructionSite.SITE_LEVEL);
        if (site == null) {
            return;
        }
        List<SiteDoor> doors = doors(account);
        List<RoomBlueprint.Bounds> occupied = occupied(account);
        var localMaterials = com.google.common.base.Suppliers.memoize(() -> availableMaterials(player));
        for (int slot = 0; slot < account.offers.length; slot++) {
            if (account.offers[slot] != null || slot >= 3 && account.incidentOffers[slot - 3] != null) {
                continue;
            }
            if (slot >= 3) {
                var incident = IncidentWork.chooseManual(site, account, player.getRandom(), slot);
                if (incident != null && (slot == 3 || player.getRandom().nextBoolean())) {
                    account.incidentOffers[slot - 3] = incident;
                    data.setDirty();
                    continue;
                }
            }
            ContractData.Accepted offer = slot == 0 && account.sequence == 0 ? sample(slot) : null;
            if (offer == null) {
                offer = generate(player, site, account, slot, doors, occupied, localMaterials);
            }
            if (offer != null) {
                account.offers[slot] = offer;
                data.setDirty();
            }
        }
    }

    private static ContractData.Accepted sample(int slot) {
        SiteDoor origin = ConstructionSite.STARTER_DOORS.get(0);
        return proposal(origin, ContractBalance.Difficulty.ONE, SampleRoomBlueprint.at(origin.lower(), origin.outward()),
                6, ContractData.Kind.SAMPLE, slot, new ContractData.Brief(ContractData.Kind.SAMPLE.title, List.of(
                        "Внутри 5×5, квадратная", "Один этаж, высота 4", "Без узоров", "Проёмов: 4, окон: 0",
                        "Свет: 2, мебель: верстак")));
    }

    private static ContractData.Accepted generate(ServerPlayer player, ServerLevel site, ContractData.Account account, int slot,
                                                  List<SiteDoor> doors, List<RoomBlueprint.Bounds> occupied,
                                                  Supplier<Predicate<Block>> localMaterials) {
        if (doors.isEmpty()) {
            return null;
        }
        UUID owner = player.getUUID();
        RandomSource random = RandomSource.create(site.getSeed() ^ owner.getLeastSignificantBits()
                ^ (long) account.sequence * 4_294_967_311L ^ slot * 71_531L);
        ContractBalance.Difficulty level = ContractBalance.selectDifficulty(random, account.completed);
        Predicate<Block> available = level.ordinal() > 1 ? block -> MaterialRarity.tier(block) > 0 : localMaterials.get();
        for (SiteDoor door : doors) {
            if (!hasDoor(site, door)) {
                continue;
            }
            var match = RoomGenerator.generate(random, level.ordinal() + 1, door.lower(), door.outward(), available,
                    generated -> scan(site, generated.blueprint(), occupied, account.highestFloor) != null
                            && classifyWindows(site, account, generated.blueprint(), occupied) != null);
            if (match.isPresent()) {
                var room = match.orElseThrow();
                var blueprint = classifyWindows(site, account, room.blueprint(), occupied);
                return proposal(door, level, blueprint, ContractBalance.wage(level, room, blueprint), ContractData.Kind.ROOM, slot,
                        new ContractData.Brief(room.title(), room.conditions()));
            }
        }
        return null;
    }

    private static Predicate<Block> availableMaterials(ServerPlayer player) {
        var sources = new java.util.HashSet<>(SAND_BIOMES);
        sources.addAll(MONUMENT_BIOMES);
        WOOD.values().forEach(wood -> sources.addAll(wood.biomes()));
        Set<ResourceKey<Biome>> nearby = IntroEvents.nearbyBiomes(player, sources);
        Map<Item, Boolean> stocks = new HashMap<>();
        return material -> availableLocally(material, nearby, item -> stocks.computeIfAbsent(item,
                product -> IntroEvents.availableSupply(player, product) > 0));
    }

    static boolean availableLocally(Block block, Set<ResourceKey<Biome>> nearby, Predicate<Item> stocked) {
        if (MaterialRarity.tier(block) == 0) {
            return false;
        }
        WoodSource wood = WOOD.get(block);
        if (wood != null) {
            return wood.biomes().stream().anyMatch(nearby::contains) || stocked.test(wood.log()) || stocked.test(block.asItem());
        }
        if (block == Blocks.SANDSTONE || GLAZING.contains(block)) {
            return SAND_BIOMES.stream().anyMatch(nearby::contains) || stocked.test(Items.SAND) || stocked.test(block.asItem());
        }
        if (block == Blocks.PRISMARINE) {
            return MONUMENT_BIOMES.stream().anyMatch(nearby::contains)
                    || stocked.test(Items.PRISMARINE_SHARD) || stocked.test(Items.PRISMARINE);
        }
        return true;
    }

    static ContractData.Accepted bind(ServerLevel site, ContractData.Account account, ContractData.Accepted offer) {
        List<RoomBlueprint.Bounds> occupied = occupied(account);
        for (SiteDoor door : doors(account)) {
            if (!hasDoor(site, door)) {
                continue;
            }
            ContractData.Accepted placed = bindFrom(site, account, offer, door, occupied);
            if (placed != null) {
                return placed;
            }
        }
        return null;
    }

    private static ContractData.Accepted bindFrom(ServerLevel site, ContractData.Account account, ContractData.Accepted offer,
                                                   SiteDoor door, List<RoomBlueprint.Bounds> occupied) {
        RoomBlueprint candidate = offer.blueprint().reorient(offer.anchor(), offer.outward(), door.lower(), door.outward());
        Placement placement = scan(site, candidate, occupied, account.highestFloor);
        if (placement == null) {
            return null;
        }
        var windows = classifyWindows(site, account, placement.blueprint(), occupied);
        return windows == null ? null : offer.rebound(door.lower(), door.outward(), windows, placement.originals());
    }

    static ContractData.Accepted extension(ServerLevel site, ContractData.Account account) {
        if (account.special != null) {
            return canResume(site, account.special) ? account.special : null;
        }
        ContractData.Accepted corridor = corridor(site, account);
        return corridor != null ? corridor : stairs(site, account);
    }

    private static ContractData.Accepted corridor(ServerLevel site, ContractData.Account account) {
        List<RoomBlueprint.Bounds> occupied = occupied(account);
        int topDoorY = ConstructionSite.START_FLOOR_Y + (account.highestFloor - 1) * ConstructionSite.FLOOR_STEP + 1;
        var entrances = doors(account).stream().filter(door -> door.lower().getY() == topDoorY && hasDoor(site, door)).toList();
        var corridor = SiteCorridorBlueprint.createFitting(entrances, blueprint -> {
            if (scan(site, blueprint, occupied, account.highestFloor) == null) {
                return false;
            }
            var withCorridor = new ArrayList<>(occupied);
            withCorridor.add(blueprint.bounds());
            return blueprint.doors().stream().skip(1).anyMatch(exit -> {
                SiteDoor door = new SiteDoor(exit.lowerPosition(), exit.outward());
                for (ContractData.Accepted offer : account.offers) {
                    if (offer != null && bindFrom(site, account, offer, door, withCorridor) != null) {
                        return true;
                    }
                }
                return false;
            });
        });
        if (corridor.isEmpty()) {
            return null;
        }
        RoomBlueprint blueprint = corridor.orElseThrow();
        RoomBlueprint.Door entry = blueprint.doors().get(0);
        Direction outward = entry.outward().getOpposite();
        Placement placement = scan(site, blueprint, occupied, account.highestFloor);
        var level = ContractBalance.Difficulty.ONE;
        return proposal(new SiteDoor(entry.lowerPosition().relative(entry.outward()), outward), level,
                placement.blueprint(), specialWage(level, placement.blueprint()), ContractData.Kind.CORRIDOR, -1,
                new ContractData.Brief(ContractData.Kind.CORRIDOR.title, List.of("Коридор шириной 3 блока, высота 4",
                        "Три новых проёма с дверями", "Факел у входа")));
    }

    static ContractData.Accepted courtyard(ServerLevel site, ContractData.Account account, ContractData.Accepted room) {
        List<RoomBlueprint.Bounds> occupied = occupied(account);
        occupied.add(room.blueprint().bounds());
        RoomBlueprint blueprint = room.blueprint();
        var yard = blueprint.windows().isEmpty()
                ? SiteCourtyardBlueprint.createFitting(blueprint, yardPlan -> scan(site, yardPlan, occupied, account.highestFloor) != null)
                : blueprint.windows().stream().filter(window -> window.destination() == WindowDestination.COURTYARD)
                        .map(window -> availableCourtyard(site, account, blueprint, window, occupied))
                        .filter(java.util.Objects::nonNull).findFirst();
        if (yard.isEmpty()) {
            return null;
        }
        Placement placement = scan(site, yard.orElseThrow(), occupied, account.highestFloor);
        var gate = placement.blueprint().doors().get(0);
        return proposal(new SiteDoor(gate.lowerPosition(), gate.outward()), room.difficulty(), placement.blueprint(),
                specialWage(room.difficulty(), placement.blueprint()), ContractData.Kind.COURTYARD, account.nextCourtyardSlot,
                new ContractData.Brief(ContractData.Kind.COURTYARD.title, List.of("Один ряд забора по периметру",
                        "Калитка напротив окна", "Пол из земли или дёрна", "Верх открыт")));
    }

    static boolean canResume(ServerLevel site, ContractData.Accepted proposal) {
        RoomBlueprint blueprint = proposal.blueprint();
        // The bounds of a staircase include untouched parts of the starter room, including its return portal.
        Iterable<BlockPos> workArea = proposal.kind() == ContractData.Kind.STAIRS
                ? blueprint.requirements().keySet() : blueprint.bounds().positions();
        for (BlockPos position : workArea) {
            if (obstructsPlacement(site, position, site.getBlockState(position))) {
                return false;
            }
        }
        return true;
    }

    private static int specialWage(ContractBalance.Difficulty level, RoomBlueprint blueprint) {
        return level.emeralds() + ContractBalance.rarityWage(level.emeralds(), blueprint);
    }

    static ContractData.Accepted stairs(ServerLevel site, ContractData.Account account) {
        if (account.highestFloor >= ConstructionSite.FLOOR_COUNT) {
            return null;
        }
        if (account.special != null) {
            return account.special;
        }
        int floor = ConstructionSite.START_FLOOR_Y + (account.highestFloor - 1) * ConstructionSite.FLOOR_STEP;
        var lowerRoom = account.rooms.stream()
                .filter(order -> order.kind() == ContractData.Kind.STAIRS
                        && order.blueprint().interior().min().getY() == floor + 1)
                .findFirst()
                .flatMap(order -> SiteStairBlueprint.lowerRoomMaterials(order.blueprint(), floor))
                .orElseGet(() -> new SiteStairBlueprint.LowerRoomMaterials(Blocks.STONE.defaultBlockState(),
                        Blocks.STONE_BRICKS.defaultBlockState()));
        var materials = SiteStairBlueprint.selectMaterials(RandomSource.create(site.getSeed() ^ (long) floor * 71_531L));
        var level = ContractBalance.Difficulty.TWO;
        return SiteStairBlueprint.createFitting(floor, materials, lowerRoom.floor(), lowerRoom.ceiling(), site::getBlockState)
                .map(blueprint -> proposal(new SiteDoor(new BlockPos(0, floor + 1, 0), Direction.WEST),
                        level, blueprint, specialWage(level, blueprint), ContractData.Kind.STAIRS, -1,
                        new ContractData.Brief(ContractData.Kind.STAIRS.title, List.of(
                                "Лестница вдоль стены стартовой комнаты", "Стартовая комната 7×7 этажом выше",
                                "Убрать отмеченные блоки перекрытия")))).orElse(null);
    }

    private static ContractData.Accepted proposal(SiteDoor door, ContractBalance.Difficulty level, RoomBlueprint blueprint,
                                                   int wage, ContractData.Kind kind, int slot, ContractData.Brief brief) {
        return new ContractData.Accepted(door.lower(), door.outward(), level, 0, false, blueprint, wage, kind, slot, 0,
                Map.of(), brief);
    }

    /** The positions just outside each window pane. A window to the street keeps them open (FR-89). */
    static List<BlockPos> windowOutlooks(RoomBlueprint room) {
        List<BlockPos> outside = new ArrayList<>();
        if (!room.windows().isEmpty()) {
            for (var window : room.windows()) {
                if (window.destination() == WindowDestination.STREET || window.destination() == WindowDestination.UNSPECIFIED) {
                    window.opening().positions().forEach(position -> outside.add(position.relative(window.outward())));
                }
            }
            return List.copyOf(outside);
        }
        RoomBlueprint.Bounds bounds = room.bounds();
        room.requirements().forEach((pos, requirement) -> {
            if (requirement.criterion() == RoomBlueprint.Criterion.WINDOWS) {
                Direction face = pos.getX() == bounds.min().getX() ? Direction.WEST
                        : pos.getX() == bounds.max().getX() ? Direction.EAST
                        : pos.getZ() == bounds.min().getZ() ? Direction.NORTH : Direction.SOUTH;
                outside.add(pos.relative(face));
            }
        });
        return outside;
    }

    private static List<SiteDoor> doors(ContractData.Account account) {
        List<SiteDoor> doors = new ArrayList<>(ConstructionSite.STARTER_DOORS);
        for (int floor = 1; floor < account.highestFloor; floor++) {
            doors.addAll(SiteStairBlueprint.upperDoors(ConstructionSite.START_FLOOR_Y + floor * ConstructionSite.FLOOR_STEP));
        }
        for (ContractData.Accepted room : account.rooms) {
            if (room.kind() == ContractData.Kind.ROOM || room.kind() == ContractData.Kind.SAMPLE || room.kind() == ContractData.Kind.CORRIDOR) {
                room.blueprint().doors().stream().skip(1).map(door -> new SiteDoor(door.lowerPosition(), door.outward()))
                        .forEach(doors::add);
            }
        }
        return doors;
    }

    static List<RoomBlueprint.Bounds> occupied(ContractData.Account account) {
        List<RoomBlueprint.Bounds> occupied = new ArrayList<>();
        account.rooms.stream().filter(order -> order.kind() != ContractData.Kind.STAIRS)
                .map(order -> order.blueprint().bounds()).forEach(occupied::add);
        account.failed.stream().map(work -> work.order().blueprint().bounds()).forEach(occupied::add);
        account.courtyards.stream().map(order -> order.blueprint().bounds()).forEach(occupied::add);
        if (account.pendingCourtyard != null) {
            occupied.add(account.pendingCourtyard.blueprint().bounds());
        }
        if (account.active != null && account.active.kind() != ContractData.Kind.STAIRS) {
            occupied.add(account.active.blueprint().bounds());
        }
        if (account.special != null && account.special.kind() == ContractData.Kind.CORRIDOR && account.special != account.active) {
            occupied.add(account.special.blueprint().bounds());
        }
        // FR-89: later rooms may not close the view from the windows of a finished or active room.
        java.util.stream.Stream.concat(account.rooms.stream(), java.util.stream.Stream.ofNullable(account.active))
                .flatMap(order -> windowOutlooks(order.blueprint()).stream())
                .map(pos -> new RoomBlueprint.Bounds(pos, pos)).forEach(occupied::add);
        return occupied;
    }

    private static boolean hasDoor(ServerLevel site, SiteDoor door) {
        BlockState lower = site.getBlockState(door.lower());
        BlockState upper = site.getBlockState(door.lower().above());
        if (!(lower.getBlock() instanceof DoorBlock) || !upper.is(lower.getBlock())) {
            return false;
        }
        Direction facing = lower.getValue(DoorBlock.FACING);
        return lower.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                && upper.getValue(DoorBlock.FACING) == facing && facing.getAxis() == door.outward().getAxis();
    }

    static Placement scan(ServerLevel site, RoomBlueprint candidate, List<RoomBlueprint.Bounds> occupied, int floorCount) {
        int lastOpen = ConstructionSite.START_FLOOR_Y + (floorCount - 1) * ConstructionSite.FLOOR_STEP;
        int next = lastOpen + ConstructionSite.FLOOR_STEP;
        if (site.isOutsideBuildHeight(candidate.bounds().min()) || site.isOutsideBuildHeight(candidate.bounds().max())
                || (floorCount < ConstructionSite.FLOOR_COUNT && candidate.bounds().max().getY() >= next)) {
            return null;
        }
        if (!windowsHaveSpace(site, candidate)) {
            return null;
        }
        for (BlockPos outside : windowOutlooks(candidate)) {
            if (occupied.stream().anyMatch(bounds -> bounds.contains(outside))
                    && !GLAZING.contains(site.getBlockState(outside).getBlock())) {
                return null;
            }
        }
        Map<BlockPos, RoomBlueprint.Requirement> requirements = new LinkedHashMap<>(candidate.requirements());
        Map<BlockPos, BlockState> originals = new LinkedHashMap<>();
        for (BlockPos position : candidate.bounds().positions()) {
            RoomBlueprint.Requirement expected = requirements.get(position);
            boolean facesExistingGlazing = expected != null && expected.criterion() == RoomBlueprint.Criterion.WINDOWS
                    && facesExistingGlazing(site, candidate.bounds(), position);
            if (Math.abs(position.getX()) <= 4 && Math.abs(position.getZ()) <= 4
                    || ConstructionSite.isReservedSiteBlock(position)
                    || occupied.stream().anyMatch(bounds -> bounds.contains(position)
                            && (!bounds.min().equals(bounds.max()) || !facesExistingGlazing))) {
                return null;
            }
            BlockState state = site.getBlockState(position);
            boolean deck = position.getY() <= lastOpen && position.getY() >= ConstructionSite.START_FLOOR_Y
                    && (position.getY() - ConstructionSite.START_FLOOR_Y) % ConstructionSite.FLOOR_STEP == 0;
            if (state.isAir()) {
                if (deck && position.getY() == candidate.bounds().min().getY()) {
                    originals.put(position, state);
                }
                continue;
            }
            if (obstructsPlacement(site, position, state)) {
                return null;
            }
            boolean column = state.is(Blocks.STONE_BRICKS) && ConstructionSite.isOriginalColumnPosition(position);
            if (expected == null) {
                if (candidate.containsInterior(position) || column || deck) {
                    requirements.put(position, new RoomBlueprint.Requirement(Blocks.AIR.defaultBlockState(), RoomBlueprint.Criterion.CLEARANCE));
                    originals.put(position, state);
                }
            } else if (!state.equals(expected.expectedState()) && !expected.replacements().contains(state)) {
                originals.put(position, state);
            }
        }
        return new Placement(RoomBlueprint.of(candidate.bounds(), candidate.interiorVolumes(), requirements, candidate.doors(),
                candidate.bonus(), candidate.windows()), Map.copyOf(originals));
    }

    private static boolean facesExistingGlazing(ServerLevel site, RoomBlueprint.Bounds bounds, BlockPos position) {
        for (Direction face : Direction.Plane.HORIZONTAL) {
            BlockPos outside = position.relative(face);
            if (!bounds.contains(outside) && GLAZING.contains(site.getBlockState(outside).getBlock())
                    && site.isEmptyBlock(outside.relative(face))) {
                return true;
            }
        }
        return false;
    }

    static boolean windowsHaveSpace(ServerLevel site, RoomBlueprint candidate) {
        RoomBlueprint.Bounds bounds = candidate.bounds();
        for (var entry : candidate.requirements().entrySet()) {
            if (entry.getValue().criterion() != RoomBlueprint.Criterion.WINDOWS) {
                continue;
            }
            BlockPos window = entry.getKey();
            int faces = 0;
            for (Direction face : Direction.Plane.HORIZONTAL) {
                BlockPos outside = window.relative(face);
                if (bounds.contains(outside)) {
                    continue;
                }
                faces++;
                BlockState next = site.getBlockState(outside);
                if (!next.isAir() && (!GLAZING.contains(next.getBlock()) || !site.isEmptyBlock(outside.relative(face)))) {
                    return false;
                }
            }
            if (faces != 1) {
                return false;
            }
        }
        return true;
    }

    private static RoomBlueprint classifyWindows(ServerLevel site, ContractData.Account account, RoomBlueprint room,
                                                  List<RoomBlueprint.Bounds> occupied) {
        if (room.windows().isEmpty()) {
            return room;
        }
        var windows = new ArrayList<RoomBlueprint.Window>();
        boolean reserved = false;
        for (var window : room.windows()) {
            WindowDestination actual = windowDestination(site, account, window, occupied);
            if (actual == null) {
                return null;
            }
            if (window.destination() == WindowDestination.UNSPECIFIED) {
                if (!reserved && actual == WindowDestination.STREET
                        && availableCourtyard(site, account, room, window, occupied) != null) {
                    actual = WindowDestination.COURTYARD;
                    reserved = true;
                }
            } else if (window.destination() != actual) {
                boolean courtyardFits = window.destination() == WindowDestination.COURTYARD && actual == WindowDestination.STREET
                        && availableCourtyard(site, account, room, window, occupied) != null;
                if (!courtyardFits) {
                    return null;
                }
                actual = WindowDestination.COURTYARD;
            }
            windows.add(window.withDestination(actual));
        }
        return room.withWindows(windows);
    }

    private static RoomBlueprint availableCourtyard(ServerLevel site, ContractData.Account account, RoomBlueprint room,
                                                   RoomBlueprint.Window window, List<RoomBlueprint.Bounds> occupied) {
        var yard = SiteCourtyardBlueprint.create(room, window).orElse(null);
        if (yard == null) {
            return null;
        }
        var reserved = new ArrayList<>(occupied);
        reserved.add(room.bounds());
        return scan(site, yard, reserved, account.highestFloor) == null ? null : yard;
    }

    static WindowDestination windowDestination(ServerLevel site, ContractData.Account account, RoomBlueprint.Window window,
                                                List<RoomBlueprint.Bounds> occupied) {
        WindowTarget target = null;
        for (BlockPos pane : window.opening().positions()) {
            BlockPos visible = pane.relative(window.outward());
            if (GLAZING.contains(site.getBlockState(visible).getBlock())) {
                visible = visible.relative(window.outward());
            }
            if (!site.isEmptyBlock(visible)) {
                return null;
            }
            WindowTarget tile = windowTarget(account, visible, occupied);
            if (tile == null || (target != null && !target.equals(tile))) {
                return null;
            }
            target = tile;
        }
        return target == null ? null : target.destination();
    }

    private static WindowTarget windowTarget(ContractData.Account account, BlockPos visible, List<RoomBlueprint.Bounds> occupied) {
        int offset = visible.getY() - ConstructionSite.START_FLOOR_Y;
        if (offset >= 0 && offset < account.highestFloor * ConstructionSite.FLOOR_STEP
                && Math.abs(visible.getX()) <= 4 && Math.abs(visible.getZ()) <= 4) {
            int layer = offset % ConstructionSite.FLOOR_STEP;
            if (layer <= 5) {
                return layer > 0 && layer < 5 && Math.abs(visible.getX()) < 4 && Math.abs(visible.getZ()) < 4
                        ? new WindowTarget(WindowDestination.COMMON_HALL, new BlockPos(0, visible.getY() - layer, 0)) : null;
            }
        }
        for (var order : account.rooms) {
            if (order.kind() != ContractData.Kind.STAIRS && order.blueprint().bounds().contains(visible)) {
                if (!order.blueprint().containsInterior(visible)) {
                    return null;
                }
                WindowDestination kind = order.kind() == ContractData.Kind.COURTYARD ? WindowDestination.COURTYARD : WindowDestination.INTERIOR;
                return new WindowTarget(kind, order.blueprint().bounds().min());
            }
        }
        return occupied.stream().anyMatch(bounds -> bounds.contains(visible)) ? null : new WindowTarget(WindowDestination.STREET, null);
    }

    private static boolean obstructsPlacement(ServerLevel site, BlockPos pos, BlockState state) {
        if (state.getDestroySpeed(site, pos) < 0 || !state.getFluidState().isEmpty()) {
            return true;
        }
        var entity = state.hasBlockEntity() ? site.getBlockEntity(pos) : null;
        return entity instanceof Container || entity != null && entity.getCapability(ForgeCapabilities.ITEM_HANDLER).isPresent();
    }

    record Placement(RoomBlueprint blueprint, Map<BlockPos, BlockState> originals) { }

    private record WindowTarget(WindowDestination destination, BlockPos origin) { }

    private record WoodSource(Item log, Set<ResourceKey<Biome>> biomes) { }
}
