/*
 * This file is part of Sponge, licensed under the MIT License (MIT).
 *
 * Copyright (c) SpongePowered <https://www.spongepowered.org>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.spongepowered.common.test.gametest.world;

import com.google.common.base.Throwables;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gamerules.GameRule;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.world.LoadWorldEvent;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.api.util.Ticks;
import org.spongepowered.api.world.DefaultWorldKeys;
import org.spongepowered.api.world.WorldTypes;
import org.spongepowered.api.world.gamerule.GameRuleHolder;
import org.spongepowered.api.world.gamerule.GameRules;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.api.world.server.WorldArchetype;
import org.spongepowered.api.world.server.WorldArchetypeType;
import org.spongepowered.api.world.server.WorldManager;
import org.spongepowered.api.world.server.storage.ServerWorldProperties;
import org.spongepowered.api.world.weather.Weather;
import org.spongepowered.api.world.weather.WeatherTypes;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Tests that the load and create callbacks of {@link ServerWorldProperties.LoadOptions} read and change a world's game
 * rules and weather. The callbacks run before the world's level is constructed, so the properties hold what they set
 * until the level takes it over. Properties loaded without their world hold what they are given in the same way, and
 * saving them saves it with the rest of the properties.
 */
@GameTestGroup("world_load_properties")
public final class WorldLoadPropertiesGameTests {

    // Loading and unloading a world finish on Sponge's async scheduler, which runs on wall-clock time while the game
    // test server ticks as fast as it can. This is a budget for a slow machine, not how long the tests take
    private static final int MAX_TICKS = 20 * 60 * 5;
    // A weather duration in ticks that no new world has. The tests turn the weather cycle off, so it stays exact
    private static final long DURATION = 2000;

    // The control: a world whose callback leaves its game rules and weather alone has the server's game rules, as
    // every new world does, and clear weather
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void createdWorldStartsWithServerRules(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_server_rules");
        final MinecraftServer server = helper.getLevel().getServer();
        final Rules serverRules = Rules.of(server.getGameRules());

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            WorldLoadPropertiesGameTests.create(key, properties -> { }).thenApplyAsync(Snapshot::of, server)
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            WorldLoadPropertiesGameTests.assertRules(helper, world, serverRules);
            GameTestAssertions.assertTrue(
                helper,
                world.weather().type().equals(WeatherTypes.CLEAR.location()) && !world.raining(),
                "The new world has weather " + world.weather() + " rather than clear weather"
            );
        });
    }

    // The game rules a create callback sets are the new world's, and the server's stay as they were
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void createCallbackSetsGameRules(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_create_rules");
        final MinecraftServer server = helper.getLevel().getServer();
        final Rules serverRules = Rules.of(server.getGameRules());
        final Rules changed = serverRules.changed();
        final List<Rules> readBack = new CopyOnWriteArrayList<>();
        final List<Rules> serverAfter = new CopyOnWriteArrayList<>();
        final Consumer<ServerWorldProperties> callback = properties -> {
            changed.set(properties);
            readBack.add(Rules.of(properties));
        };

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            WorldLoadPropertiesGameTests.create(key, callback)
                .thenApplyAsync(world -> {
                    serverAfter.add(Rules.of(server.getGameRules()));
                    return Snapshot.of(world);
                }, server)
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            GameTestAssertions.assertTrue(
                helper,
                readBack.equals(List.of(changed)),
                "The create callback read back game rules " + readBack + " rather than " + changed
            );
            WorldLoadPropertiesGameTests.assertRules(helper, world, changed);
            GameTestAssertions.assertTrue(
                helper,
                serverAfter.equals(List.of(serverRules)),
                "The create callback changed the server's game rules to " + serverAfter + " from " + serverRules
            );
        });
    }

    // A create callback gives the new world rain for a set time, so the level is already raining as it loads
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void createCallbackSetsRain(final GameTestHelper helper) {
        final Ticks duration = Ticks.of(WorldLoadPropertiesGameTests.DURATION);
        WorldLoadPropertiesGameTests.succeedWithWeather(
            helper,
            ResourceKey.sponge("gametest_create_rain"),
            properties -> properties.setWeather(WeatherTypes.RAIN.get(), duration),
            new Forecast(WeatherTypes.RAIN.location(), duration)
        );
    }

    // A create callback gives the new world thunder that never ends, so the level is already thundering as it loads
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void createCallbackSetsEndlessThunder(final GameTestHelper helper) {
        WorldLoadPropertiesGameTests.succeedWithWeather(
            helper,
            ResourceKey.sponge("gametest_create_thunder"),
            properties -> properties.setWeather(WeatherTypes.THUNDER.get(), Ticks.infinite()),
            new Forecast(WeatherTypes.THUNDER.location(), Ticks.infinite())
        );
    }

    // The weather a create callback sets last replaces what it set before, here the thunder of the one-argument setter
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void createCallbackSetsClearWeather(final GameTestHelper helper) {
        final Ticks duration = Ticks.of(WorldLoadPropertiesGameTests.DURATION);
        WorldLoadPropertiesGameTests.succeedWithWeather(
            helper,
            ResourceKey.sponge("gametest_create_clear"),
            properties -> {
                properties.setWeather(WeatherTypes.THUNDER.get());
                properties.setWeather(WeatherTypes.CLEAR.get(), duration);
            },
            new Forecast(WeatherTypes.CLEAR.location(), duration)
        );
    }

    // A create callback reads what the new world will have, the server's game rules and clear weather, before the world
    // exists. A call with a null argument fails with a NullPointerException and changes nothing
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void createCallbackReadsNewWorldValues(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_create_reads");
        final MinecraftServer server = helper.getLevel().getServer();
        final Rules serverRules = Rules.of(server.getGameRules());
        final List<NewWorld> read = new CopyOnWriteArrayList<>();
        final Consumer<ServerWorldProperties> callback = properties -> {
            // The calls with a null argument come first, so the reads after them show that they changed nothing
            final List<Boolean> rejectedNulls = List.of(
                WorldLoadPropertiesGameTests.rejectsNull(() -> properties.gameRule(null)),
                WorldLoadPropertiesGameTests.rejectsNull(() -> properties.setGameRule(null, true)),
                WorldLoadPropertiesGameTests.rejectsNull(
                    () -> properties.setGameRule(GameRules.KEEP_INVENTORY.get(), null)
                ),
                WorldLoadPropertiesGameTests.rejectsNull(() -> properties.setWeather(null)),
                WorldLoadPropertiesGameTests.rejectsNull(() -> properties.setWeather(null, Ticks.zero())),
                WorldLoadPropertiesGameTests.rejectsNull(() -> properties.setWeather(WeatherTypes.RAIN.get(), null))
            );
            // We compare with the server's rules as they are when the world copies them
            final net.minecraft.world.level.gamerules.GameRules rules = server.getGameRules();
            final Map<?, ?> serverGameRules = rules.availableRules()
                .collect(Collectors.toMap(rule -> rule, rules::get));
            read.add(new NewWorld(
                properties.world().isPresent(),
                properties.gameRules(),
                serverGameRules,
                Forecast.of(properties.require(Keys.WEATHER)),
                rejectedNulls
            ));
        };

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            WorldLoadPropertiesGameTests.create(key, callback).thenApplyAsync(Snapshot::of, server)
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            GameTestAssertions.assertTrue(helper, read.size() == 1, "The callback ran " + read.size() + " times");
            final NewWorld newWorld = read.get(0);
            GameTestAssertions.assertFalse(helper, newWorld.loaded(), "The create callback found the world loaded");
            GameTestAssertions.assertTrue(
                helper,
                newWorld.gameRules().equals(newWorld.serverGameRules()),
                "The create callback read game rules " + newWorld.gameRules() + " rather than the server's "
                    + newWorld.serverGameRules()
            );
            GameTestAssertions.assertTrue(
                helper,
                newWorld.weather().type().equals(WeatherTypes.CLEAR.location()),
                "The create callback read weather " + newWorld.weather() + " rather than clear weather"
            );
            GameTestAssertions.assertFalse(
                helper,
                newWorld.rejectedNulls().contains(false),
                "The calls with a null argument failed with a NullPointerException as " + newWorld.rejectedNulls()
            );
            WorldLoadPropertiesGameTests.assertRules(helper, world, serverRules);
            GameTestAssertions.assertTrue(
                helper,
                world.weather().type().equals(WeatherTypes.CLEAR.location()),
                "The new world has weather " + world.weather() + " rather than clear weather"
            );
        });
    }

    // A world takes the server's game rules until its level first saves its own. Properties that are created and saved
    // without changing their game rules or weather save neither, so a load callback still reads the server's rules as
    // they are then. The test changes one of the server's rules only inside that callback, which runs in the same task
    // as the world's construction, so no other world can copy the change
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void readPropertiesKeepTakingServerRules(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_server_rules_taken");
        final MinecraftServer server = helper.getLevel().getServer();
        final WorldManager manager = Sponge.server().worldManager();
        final GameRule<Integer> radiusRule = net.minecraft.world.level.gamerules.GameRules.RESPAWN_RADIUS;
        final int radius = server.getGameRules().get(radiusRule);
        final Rules serverRules = Rules.of(server.getGameRules());
        final Rules changed = serverRules.changed();
        final List<Rules> readRules = new CopyOnWriteArrayList<>();
        final List<Forecast> readWeather = new CopyOnWriteArrayList<>();
        final List<Integer> radii = new CopyOnWriteArrayList<>();
        final ServerWorldProperties.LoadOptions create = ServerWorldProperties.LoadOptions.create(
            WorldLoadPropertiesGameTests.archetype(),
            properties -> properties.setPerformsSpawnLogic(false)
        );
        // Properties created without their world keep no dimension, so loading them needs one to fall back on
        final ServerWorldProperties.LoadOptions load = ServerWorldProperties.LoadOptions.builder()
            .load()
            .fallbackWorldArchetype(WorldLoadPropertiesGameTests.archetype())
            .loadCallback(properties -> {
                server.getGameRules().set(radiusRule, radius + 1, null);
                try {
                    changed.set(properties);
                    radii.add(properties.gameRule(GameRules.RESPAWN_RADIUS.get()));
                } finally {
                    server.getGameRules().set(radiusRule, radius, null);
                }
            })
            .build();

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            manager.deleteWorld(key)
                .thenCompose($ -> WorldLoadPropertiesGameTests.loadProperties(key, create))
                .thenComposeAsync(properties -> {
                    readRules.add(Rules.of(properties));
                    readWeather.add(Forecast.of(properties.require(Keys.WEATHER)));
                    return WorldLoadPropertiesGameTests.save(properties);
                }, server)
                .thenCompose($ -> manager.loadWorld(key, load))
                .thenApplyAsync(world -> {
                    radii.add(world.orElseThrow().properties().gameRule(GameRules.RESPAWN_RADIUS.get()));
                    radii.add(((ServerLevel) world.orElseThrow()).getGameRules().get(radiusRule));
                    return Snapshot.of(world.orElseThrow());
                }, server)
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            GameTestAssertions.assertTrue(
                helper,
                readRules.equals(List.of(serverRules))
                && readWeather.size() == 1
                && readWeather.get(0).type().equals(WeatherTypes.CLEAR.location()),
                "The created properties read game rules " + readRules + " and weather " + readWeather
                    + " rather than the server's " + serverRules + " and clear weather"
            );
            GameTestAssertions.assertTrue(
                helper,
                radii.equals(List.of(radius + 1, radius + 1, radius + 1)),
                "The load callback, the world's properties and its level have respawn radius " + radii
                    + " rather than the server's " + (radius + 1) + " as the world loaded"
            );
            WorldLoadPropertiesGameTests.assertRules(helper, world, changed);
        });
    }

    // Only the operation that runs calls its callback. A load callback reads what the world saved, which includes what
    // the create callback set, and the world keeps what the load callback leaves alone
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void loadCallbackReadsSavedValues(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_load_callback");
        final MinecraftServer server = helper.getLevel().getServer();
        final WorldManager manager = Sponge.server().worldManager();
        final Rules serverRules = Rules.of(server.getGameRules());
        final Rules created = new Rules(!serverRules.keepInventory(), serverRules.entityCramming());
        final Rules changed = serverRules.changed();
        final Forecast rain = new Forecast(
            WeatherTypes.RAIN.location(),
            Ticks.of(WorldLoadPropertiesGameTests.DURATION)
        );
        final List<String> callbacks = new CopyOnWriteArrayList<>();
        final List<Rules> savedRules = new CopyOnWriteArrayList<>();
        final List<Forecast> savedWeather = new CopyOnWriteArrayList<>();
        final ServerWorldProperties.LoadOptions options = ServerWorldProperties.LoadOptions.builder()
            .load()
            .loadCallback(properties -> {
                callbacks.add("load");
                savedRules.add(Rules.of(properties));
                savedWeather.add(Forecast.of(properties.require(Keys.WEATHER)));
                properties.setGameRule(GameRules.MAX_ENTITY_CRAMMING.get(), changed.entityCramming());
            })
            .create(WorldLoadPropertiesGameTests.archetype())
            .createCallback(properties -> {
                callbacks.add("create");
                properties.setPerformsSpawnLogic(false);
                properties.setGameRule(GameRules.ADVANCE_WEATHER.get(), false);
                properties.setGameRule(GameRules.KEEP_INVENTORY.get(), created.keepInventory());
                properties.setWeather(WeatherTypes.RAIN.get(), rain.remaining());
            })
            .build();

        final CompletableFuture<List<Snapshot>> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            manager.deleteWorld(key)
                .thenCompose($ -> manager.loadWorld(key, options))
                .thenApplyAsync(world -> Snapshot.of(world.orElseThrow()), server)
                .thenCompose(first -> WorldLoadPropertiesGameTests.unload(key)
                    .thenCompose($ -> manager.loadWorld(key, options))
                    .thenApplyAsync(world -> List.of(first, Snapshot.of(world.orElseThrow())), server))
        );

        helper.succeedWhen(() -> {
            final List<Snapshot> worlds = WorldLoadPropertiesGameTests.finished(helper, loaded);
            GameTestAssertions.assertTrue(
                helper,
                callbacks.equals(List.of("create", "load")),
                "The callbacks ran as " + callbacks + " rather than create, then load"
            );
            WorldLoadPropertiesGameTests.assertRules(helper, worlds.get(0), created);
            GameTestAssertions.assertTrue(
                helper,
                savedRules.equals(List.of(created)) && savedWeather.equals(List.of(rain)),
                "The load callback read game rules " + savedRules + " and weather " + savedWeather
                    + " rather than the saved " + created + " and " + rain
            );
            WorldLoadPropertiesGameTests.assertRules(helper, worlds.get(1), changed);
            GameTestAssertions.assertTrue(
                helper,
                worlds.get(1).weather().equals(rain),
                "The loaded world has weather " + worlds.get(1).weather() + " rather than the saved " + rain
            );
        });
    }

    // Properties loaded without their world, here first created that way, keep the game rules and weather they are
    // given. Saving them saves those, so the properties read them when loaded again and the world loads with them.
    // What the properties are given and never save is lost with them
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void unloadedPropertiesSaveRulesAndWeather(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_unloaded_rules");
        final MinecraftServer server = helper.getLevel().getServer();
        final WorldManager manager = Sponge.server().worldManager();
        final Rules serverRules = Rules.of(server.getGameRules());
        final Rules created = new Rules(!serverRules.keepInventory(), serverRules.entityCramming());
        final Rules changed = serverRules.changed();
        final Forecast rain = new Forecast(
            WeatherTypes.RAIN.location(),
            Ticks.of(WorldLoadPropertiesGameTests.DURATION)
        );
        final Forecast thunder = new Forecast(WeatherTypes.THUNDER.location(), rain.remaining());
        final List<Rules> rules = new CopyOnWriteArrayList<>();
        final List<Forecast> weather = new CopyOnWriteArrayList<>();
        final ServerWorldProperties.LoadOptions create = ServerWorldProperties.LoadOptions.create(
            WorldLoadPropertiesGameTests.archetype(),
            properties -> {
                properties.setPerformsSpawnLogic(false);
                properties.setGameRule(GameRules.ADVANCE_WEATHER.get(), false);
                created.set(properties);
                properties.setWeather(WeatherTypes.RAIN.get(), rain.remaining());
            }
        );
        // Properties created without their world keep no dimension, so loading them needs one to fall back on
        final ServerWorldProperties.LoadOptions load = ServerWorldProperties.LoadOptions.builder()
            .load()
            .fallbackWorldArchetype(WorldLoadPropertiesGameTests.archetype())
            .build();

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            manager.deleteWorld(key)
                .thenCompose($ -> WorldLoadPropertiesGameTests.loadProperties(key, create))
                .thenComposeAsync(WorldLoadPropertiesGameTests::save, server)
                .thenCompose($ -> WorldLoadPropertiesGameTests.loadProperties(key, load))
                .thenComposeAsync(properties -> {
                    rules.add(Rules.of(properties));
                    weather.add(Forecast.of(properties.require(Keys.WEATHER)));
                    changed.set(properties);
                    properties.setWeather(WeatherTypes.THUNDER.get(), thunder.remaining());
                    return WorldLoadPropertiesGameTests.save(properties);
                }, server)
                .thenCompose($ -> WorldLoadPropertiesGameTests.loadProperties(key, load))
                .thenApplyAsync(properties -> {
                    rules.add(Rules.of(properties));
                    weather.add(Forecast.of(properties.require(Keys.WEATHER)));
                    // We never save these, so the world loads without them
                    serverRules.set(properties);
                    properties.setWeather(WeatherTypes.CLEAR.get(), rain.remaining());
                    return true;
                }, server)
                .thenCompose($ -> manager.loadWorld(key, load))
                .thenApplyAsync(world -> Snapshot.of(world.orElseThrow()), server)
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            GameTestAssertions.assertTrue(
                helper,
                rules.equals(List.of(created, changed)) && weather.equals(List.of(rain, thunder)),
                "The properties read game rules " + rules + " and weather " + weather + " rather than the saved "
                    + created + " and " + rain + ", then " + changed + " and " + thunder
            );
            WorldLoadPropertiesGameTests.assertRules(helper, world, changed);
            GameTestAssertions.assertTrue(
                helper,
                world.weather().equals(thunder),
                "The loaded world has weather " + world.weather() + " rather than the saved " + thunder
            );
        });
    }

    // A create callback that fails loads no world and leaves nothing behind, so the world created next starts over
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void failedCreateCallbackLoadsNoWorld(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_failed_callback");
        final MinecraftServer server = helper.getLevel().getServer();
        final WorldManager manager = Sponge.server().worldManager();
        final Rules serverRules = Rules.of(server.getGameRules());
        final IllegalStateException failure = new IllegalStateException("The create callback failed on purpose");
        final ServerWorldProperties.LoadOptions failing = ServerWorldProperties.LoadOptions.create(
            WorldLoadPropertiesGameTests.archetype(),
            properties -> {
                properties.setPerformsSpawnLogic(false);
                serverRules.changed().set(properties);
                throw failure;
            }
        );
        final List<@Nullable Throwable> errors = new CopyOnWriteArrayList<>();
        final List<Boolean> exists = new CopyOnWriteArrayList<>();

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            manager.deleteWorld(key)
                .thenCompose($ -> manager.loadWorld(key, failing))
                .handleAsync(($, error) -> {
                    errors.add(error);
                    exists.add(manager.world(key).isPresent() || manager.worldExists(key));
                    return true;
                }, server)
                .thenCompose($ -> WorldLoadPropertiesGameTests.create(key, properties -> { }))
                .thenApplyAsync(Snapshot::of, server)
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            GameTestAssertions.assertTrue(
                helper,
                errors.size() == 1 && exists.size() == 1,
                "The failed load was looked at " + errors.size() + " times"
            );
            final @Nullable Throwable error = errors.get(0);
            GameTestAssertions.assertTrue(
                helper,
                error != null && Throwables.getCausalChain(error).contains(failure),
                "Loading the world with a failing create callback ended with " + error + " rather than its failure"
            );
            GameTestAssertions.assertFalse(helper, exists.get(0), "The world exists though its create callback failed");
            WorldLoadPropertiesGameTests.assertRules(helper, world, serverRules);
        });
    }

    // A loaded world's properties change the game rules and weather of its level, and the server's stay as they were
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void loadedWorldPropertiesChangeItsLevel(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_loaded_rules");
        final MinecraftServer server = helper.getLevel().getServer();
        final Rules serverRules = Rules.of(server.getGameRules());
        final Rules changed = serverRules.changed();
        final Forecast rain = new Forecast(
            WeatherTypes.RAIN.location(),
            Ticks.of(WorldLoadPropertiesGameTests.DURATION)
        );
        final List<Rules> serverAfter = new CopyOnWriteArrayList<>();

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            WorldLoadPropertiesGameTests.create(key, properties -> { })
                .thenApplyAsync(world -> {
                    changed.set(world.properties());
                    world.properties().setWeather(WeatherTypes.RAIN.get(), rain.remaining());
                    serverAfter.add(Rules.of(server.getGameRules()));
                    return Snapshot.of(world);
                }, server)
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            WorldLoadPropertiesGameTests.assertRules(helper, world, changed);
            GameTestAssertions.assertTrue(
                helper,
                world.weather().equals(rain),
                "The loaded world has weather " + world.weather() + " rather than " + rain
            );
            GameTestAssertions.assertTrue(
                helper,
                serverAfter.equals(List.of(serverRules)),
                "Setting the loaded world's game rules changed the server's to " + serverAfter + " from " + serverRules
            );
        });
    }

    // A world whose dimension has no weather never prepares weather, yet it takes over what its create callback set as
    // it is constructed, and saves it. The test reads nothing of the world before it unloads, so nothing else takes the
    // weather over. Properties kept from that first load, and left alone while the world loads again, then read what
    // the world saved last once it unloads again
    @GameTest(maxTicks = WorldLoadPropertiesGameTests.MAX_TICKS)
    void worldWithoutWeatherKeepsCallbackWeather(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_no_weather");
        final MinecraftServer server = helper.getLevel().getServer();
        final WorldManager manager = Sponge.server().worldManager();
        final Rules serverRules = Rules.of(server.getGameRules());
        final Rules changed = serverRules.changed();
        final Rules reverted = new Rules(serverRules.keepInventory(), changed.entityCramming());
        final Forecast rain = new Forecast(
            WeatherTypes.RAIN.location(),
            Ticks.of(WorldLoadPropertiesGameTests.DURATION)
        );
        // The default world's generator, under a dimension type that has no weather
        final WorldArchetypeType type = WorldArchetypeType.builder()
            .from(WorldLoadPropertiesGameTests.archetype().type())
            .worldType(WorldTypes.THE_NETHER.get())
            .build();
        final ServerWorldProperties.LoadOptions create = ServerWorldProperties.LoadOptions.create(
            WorldArchetype.of(type),
            properties -> {
                properties.setPerformsSpawnLogic(false);
                changed.set(properties);
                properties.setWeather(WeatherTypes.RAIN.get(), rain.remaining());
            }
        );
        final List<ServerWorldProperties> kept = new CopyOnWriteArrayList<>();
        final List<Rules> keptRules = new CopyOnWriteArrayList<>();
        final List<Forecast> keptWeather = new CopyOnWriteArrayList<>();

        final CompletableFuture<Snapshot> reloaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            manager.deleteWorld(key)
                .thenCompose($ -> manager.loadWorld(key, create))
                .thenApplyAsync(world -> kept.add(world.orElseThrow().properties()), server)
                .thenCompose($ -> WorldLoadPropertiesGameTests.unload(key))
                .thenCompose($ -> manager.loadWorld(key))
                .thenApplyAsync(world -> {
                    final Snapshot snapshot = Snapshot.of(world.orElseThrow());
                    reverted.set(world.orElseThrow().properties());
                    return snapshot;
                }, server)
                .thenCompose(snapshot -> WorldLoadPropertiesGameTests.unload(key)
                    .thenApplyAsync($ -> {
                        keptRules.add(Rules.of(kept.get(0)));
                        keptWeather.add(Forecast.of(kept.get(0).require(Keys.WEATHER)));
                        return snapshot;
                    }, server))
        );

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, reloaded);
            WorldLoadPropertiesGameTests.assertRules(helper, world, changed);
            GameTestAssertions.assertTrue(
                helper,
                world.weather().equals(rain) && !world.raining(),
                "The world loaded again with weather " + world.weather() + " and raining " + world.raining()
                    + " rather than the saved " + rain + " without raining"
            );
            GameTestAssertions.assertTrue(
                helper,
                keptRules.equals(List.of(reverted)) && keptWeather.equals(List.of(rain)),
                "The properties kept from the first load read game rules " + keptRules + " and weather " + keptWeather
                    + " rather than the saved " + reverted + " and " + rain
            );
        });
    }

    // Creates the world with the weather the callback sets, and with the weather cycle off so it keeps that weather
    // exactly. Succeeds once the callback has read the weather back, the level has prepared it as it was constructed,
    // and the properties of the loaded world report it
    private static void succeedWithWeather(
        final GameTestHelper helper,
        final ResourceKey key,
        final Consumer<ServerWorldProperties> weather,
        final Forecast expected
    ) {
        final MinecraftServer server = helper.getLevel().getServer();
        final List<Forecast> readBack = new CopyOnWriteArrayList<>();
        final List<Snapshot> loads = new CopyOnWriteArrayList<>();
        final EventListener<LoadWorldEvent> listener = WorldLoadPropertiesGameTests.loads(key, loads);
        final Consumer<ServerWorldProperties> callback = properties -> {
            properties.setGameRule(GameRules.ADVANCE_WEATHER.get(), false);
            weather.accept(properties);
            readBack.add(Forecast.of(properties.require(Keys.WEATHER)));
        };

        final CompletableFuture<Snapshot> loaded = WorldLoadPropertiesGameTests.deleteAfter(
            key,
            WorldLoadPropertiesGameTests.create(key, callback).thenApplyAsync(Snapshot::of, server)
        );
        loaded.whenCompleteAsync(($, $$) -> Sponge.eventManager().unregisterListeners(listener), server);

        helper.succeedWhen(() -> {
            final Snapshot world = WorldLoadPropertiesGameTests.finished(helper, loaded);
            final boolean raining = !expected.type().equals(WeatherTypes.CLEAR.location());
            final boolean thundering = expected.type().equals(WeatherTypes.THUNDER.location());
            GameTestAssertions.assertTrue(
                helper,
                readBack.equals(List.of(expected)),
                "The create callback read back weather " + readBack + " rather than " + expected
            );
            GameTestAssertions.assertTrue(
                helper,
                loads.size() == 1 && loads.get(0).raining() == raining && loads.get(0).thundering() == thundering,
                "The world loaded as " + loads + " rather than raining " + raining + " and thundering " + thundering
            );
            GameTestAssertions.assertTrue(
                helper,
                world.weather().equals(expected),
                "The world's properties have weather " + world.weather() + " rather than " + expected
            );
        });
    }

    // Creates the world from the default world's type, after deleting any world an earlier run left. Spawn logic is
    // off, so creating the world generates next to nothing
    private static CompletableFuture<ServerWorld> create(
        final ResourceKey key,
        final Consumer<ServerWorldProperties> callback
    ) {
        final WorldManager manager = Sponge.server().worldManager();
        final ServerWorldProperties.LoadOptions options = ServerWorldProperties.LoadOptions.create(
            WorldLoadPropertiesGameTests.archetype(),
            properties -> {
                properties.setPerformsSpawnLogic(false);
                callback.accept(properties);
            }
        );
        return manager.deleteWorld(key)
            .thenCompose($ -> manager.loadWorld(key, options))
            .thenApply(world -> world.orElseThrow(() -> new IllegalStateException(key + " was not created")));
    }

    // Uses the default world's own type, since a newly built chunk generator fails to encode on Forge
    private static WorldArchetype archetype() {
        final ServerWorld defaultWorld = Sponge.server().worldManager().world(DefaultWorldKeys.DEFAULT).orElseThrow();
        return WorldArchetype.of(defaultWorld.properties().worldArchetypeType());
    }

    private static CompletableFuture<ServerWorldProperties> loadProperties(
        final ResourceKey key,
        final ServerWorldProperties.LoadOptions options
    ) {
        return Sponge.server().worldManager().loadProperties(key, options)
            .thenApply(properties -> properties.orElseThrow(
                () -> new IllegalStateException("The properties of " + key + " were not loaded")
            ));
    }

    private static CompletableFuture<Boolean> save(final ServerWorldProperties properties) {
        return Sponge.server().worldManager().saveProperties(properties)
            .thenApply(saved -> {
                if (!saved) {
                    throw new IllegalStateException("The properties of " + properties.key() + " were not saved");
                }
                return true;
            });
    }

    private static CompletableFuture<Boolean> unload(final ResourceKey key) {
        return Sponge.server().worldManager().unloadWorld(key)
            .thenApply(unloaded -> {
                if (!unloaded) {
                    throw new IllegalStateException(key + " was not unloaded");
                }
                return true;
            });
    }

    // Deletes the world once the work is done, whether or not it failed, and then completes as the work did
    private static <T> CompletableFuture<T> deleteAfter(final ResourceKey key, final CompletableFuture<T> work) {
        return work.handle(($, $$) -> true)
            .thenCompose($ -> Sponge.server().worldManager().deleteWorld(key))
            .thenCompose($ -> work);
    }

    // Records the world each time it loads, once its level is constructed and before it ticks
    private static EventListener<LoadWorldEvent> loads(final ResourceKey key, final List<Snapshot> loads) {
        final EventListener<LoadWorldEvent> listener = event -> {
            if (event.world().key().equals(key)) {
                loads.add(Snapshot.of(event.world()));
            }
        };
        SpongeGameTests.listen(LoadWorldEvent.class, listener);
        return listener;
    }

    // Gets whether the call fails with a NullPointerException for its null argument
    private static boolean rejectsNull(final Runnable call) {
        try {
            call.run();
        } catch (final NullPointerException e) {
            return true;
        }
        return false;
    }

    // Asserts the world's properties report the game rules and its level uses them
    private static void assertRules(final GameTestHelper helper, final Snapshot world, final Rules expected) {
        GameTestAssertions.assertTrue(
            helper,
            world.rules().equals(expected),
            "The world's properties have game rules " + world.rules() + " rather than " + expected
        );
        GameTestAssertions.assertTrue(
            helper,
            world.levelRules().equals(expected),
            "The world's level has game rules " + world.levelRules() + " rather than " + expected
        );
    }

    private static <T> T finished(final GameTestHelper helper, final CompletableFuture<T> future) {
        GameTestAssertions.assertTrue(helper, future.isDone(), "The world has not finished loading and deleting");
        if (future.isCompletedExceptionally()) {
            GameTestAssertions.assertTrue(
                helper,
                false,
                "Loading or deleting the world failed: " + future.handle(($, error) -> error).join()
            );
        }
        return future.join();
    }

    // The game rules the tests set, each relative to the server's so that a test never sets the value it starts with
    private record Rules(boolean keepInventory, int entityCramming) {

        // Reads the rules through the API
        static Rules of(final GameRuleHolder holder) {
            return new Rules(
                holder.gameRule(GameRules.KEEP_INVENTORY.get()),
                holder.gameRule(GameRules.MAX_ENTITY_CRAMMING.get())
            );
        }

        // Reads the rules that vanilla uses, a level's or the server's
        static Rules of(final net.minecraft.world.level.gamerules.GameRules rules) {
            return new Rules(
                rules.get(net.minecraft.world.level.gamerules.GameRules.KEEP_INVENTORY),
                rules.get(net.minecraft.world.level.gamerules.GameRules.MAX_ENTITY_CRAMMING)
            );
        }

        Rules changed() {
            return new Rules(!this.keepInventory, this.entityCramming + 1);
        }

        void set(final GameRuleHolder holder) {
            holder.setGameRule(GameRules.KEEP_INVENTORY.get(), this.keepInventory);
            holder.setGameRule(GameRules.MAX_ENTITY_CRAMMING.get(), this.entityCramming);
        }
    }

    // The weather that the API reports, by the key of its type
    private record Forecast(ResourceKey type, Ticks remaining) {

        static Forecast of(final Weather weather) {
            return new Forecast(weather.type().key(RegistryTypes.WEATHER_TYPE), weather.remainingDuration());
        }
    }

    // A loaded world: the game rules its properties report, those its level uses, the weather its properties report,
    // and whether its level is raining and thundering
    private record Snapshot(Rules rules, Rules levelRules, Forecast weather, boolean raining, boolean thundering) {

        static Snapshot of(final ServerWorld world) {
            final ServerLevel level = (ServerLevel) world;
            return new Snapshot(
                Rules.of(world.properties()),
                Rules.of(level.getGameRules()),
                Forecast.of(world.properties().require(Keys.WEATHER)),
                level.isRaining(),
                level.isThundering()
            );
        }
    }

    // What a create callback read of its new world, with the server's game rules at the time, and whether each of its
    // calls with a null argument failed
    private record NewWorld(
        boolean loaded,
        Map<?, ?> gameRules,
        Map<?, ?> serverGameRules,
        Forecast weather,
        List<Boolean> rejectedNulls
    ) {
    }
}
