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
package org.spongepowered.common.test.gametest;

import io.leangen.geantyref.TypeToken;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.EventListenerRegistration;
import org.spongepowered.api.event.Order;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.launch.Launch;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Collects every gametest of the running launch: the {@link GameTest} methods of every {@link GameTestGroup} class
 * under the roots the build names, whether Sponge's own or a plugin's.
 */
public final class SpongeGameTests {

    /**
     * Where the gametest classes are, as the build knows: {@code [<plugin id>=]<path>&<path>;...}, each path a directory
     * of compiled classes or a jar. Sponge's own roots name no plugin, so its tests are unprefixed.
     */
    public static final String ROOTS = "sponge.gametest.roots";

    private static final Logger LOGGER = LogManager.getLogger("sponge");

    private static final Pattern WORD_START = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");
    // 1.21.1 ships no empty test structure, so the default is ours, served from the Sponge plugin's own resources
    private static final String EMPTY = "minecraft:empty";
    private static final String SPONGE_EMPTY = "sponge:empty";
    private static final String GROUP = Type.getDescriptor(GameTestGroup.class);
    // Each found test class and the plugin its root names, if any
    private static final Map<Class<?>, String> OWNERS = new HashMap<>();
    // Listeners asked for before plugins are created, when there is no plugin to own them yet: gametest classes may
    // be created that early, and a test class's constructor is where it listens for the server starting
    private static @Nullable List<Runnable> pendingListeners = new ArrayList<>();
    // Test classes and plugins may be created on different threads
    private static final Object LISTENERS_LOCK = new Object();

    public static List<TestFunction> all() {
        return Holder.ALL;
    }

    /**
     * What vanilla runs before each batch, by batch name. 1.21.1 has no test environments, but batches each group on
     * its own, so a group's {@link GameTestGroup#environment()} is set up before its batch and torn down after it.
     */
    public static Map<String, Consumer<ServerLevel>> beforeBatch() {
        return Holder.BEFORE_BATCH;
    }

    /** What vanilla runs after each batch, by batch name, see {@link #beforeBatch()} */
    public static Map<String, Consumer<ServerLevel>> afterBatch() {
        return Holder.AFTER_BATCH;
    }

    /** Whether the method is a gametest this launch can run: a {@link GameTest#client()} test only where a client is present */
    public static boolean isTest(final Method method) {
        final GameTest test = method.getAnnotation(GameTest.class);
        return test != null && (!test.client() || !Launch.instance().dedicatedServer());
    }

    /**
     * {@code <group>.<method_name>}, e.g. {@code piston.push_row} for {@code PistonGameTests#pushRow}. Test functions
     * are named rather than keyed before 1.21.5, and {@code /test} only takes unquoted words, so this is the
     * {@code sponge:<group>/<method_name>} id of later versions in the form vanilla names its own tests.
     */
    public static String name(final Method method) {
        return SpongeGameTests.group(method) + "." + SpongeGameTests.WORD_START.matcher(method.getName()).replaceAll("_").toLowerCase();
    }

    /** Runs every test of the class with {@code /test runall <group>}; a plugin's groups carry its id */
    public static String group(final Method method) {
        final Class<?> type = method.getDeclaringClass();
        final GameTestGroup group = type.getAnnotation(GameTestGroup.class);
        if (group == null) {
            throw new IllegalStateException(type.getName() + " has gametests but no @GameTestGroup");
        }
        final String plugin = group.plugin().isEmpty() ? SpongeGameTests.OWNERS.getOrDefault(type, "") : group.plugin();
        return plugin.isEmpty() ? group.value() : plugin + "." + group.value();
    }

    public static <E extends Event> void listen(final Class<E> type, final EventListener<? super E> listener) {
        SpongeGameTests.listen(TypeToken.get(type), Order.DEFAULT, listener);
    }

    // ponytail: a test that times out never reaches its unregister; harmless since listeners filter by position
    // and the gametest server exits afterwards. Unregister from a GameTestListener if tests ever share a long-lived server.
    public static <E extends Event> void listen(final TypeToken<E> type, final Order order, final EventListener<? super E> listener) {
        final Runnable register = () -> Sponge.eventManager().registerListener(EventListenerRegistration.builder(type)
            .plugin(Launch.instance().commonPlugin())
            .order(order)
            .listener(listener)
            .build());
        synchronized (SpongeGameTests.LISTENERS_LOCK) {
            if (SpongeGameTests.pendingListeners != null) {
                SpongeGameTests.pendingListeners.add(register);
                return;
            }
        }
        register.run();
    }

    /** Registers the listeners asked for so far, and any later ones at once, now that plugins are being created */
    static void registerPendingListeners() {
        synchronized (SpongeGameTests.LISTENERS_LOCK) {
            if (SpongeGameTests.pendingListeners != null) {
                SpongeGameTests.pendingListeners.forEach(Runnable::run);
                SpongeGameTests.pendingListeners = null;
            }
        }
    }

    private static Stream<TestFunction> tests(final Class<?> type) {
        final Object instance = SpongeGameTests.instantiate(type, "Gametest class");
        return Arrays.stream(type.getDeclaredMethods()).filter(SpongeGameTests::isTest).map(method -> SpongeGameTests.test(instance, method));
    }

    private static <T> T instantiate(final Class<T> type, final String what) {
        try {
            final Constructor<T> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (final InvocationTargetException e) {
            throw new IllegalStateException("Creating " + what.toLowerCase(Locale.ROOT) + " " + type.getName() + " failed", e.getCause());
        } catch (final ReflectiveOperationException e) {
            throw new IllegalStateException(what + " " + type.getName() + " needs a no-argument constructor", e);
        }
    }

    // Instance methods rather than static: IntelliJ only gives non-static methods a run icon
    private static TestFunction test(final Object instance, final Method method) {
        if (Modifier.isStatic(method.getModifiers()) || !Arrays.equals(method.getParameterTypes(), new Class<?>[] {GameTestHelper.class})) {
            throw new IllegalStateException("@GameTest " + method + " must not be static, and must take only a GameTestHelper");
        }
        final GameTest test = method.getAnnotation(GameTest.class);
        final String structure = SpongeGameTests.EMPTY.equals(test.structure()) ? SpongeGameTests.SPONGE_EMPTY : test.structure();
        return new TestFunction(SpongeGameTests.group(method), SpongeGameTests.name(method), structure, Rotation.NONE, test.maxTicks(),
            test.setupTicks(), test.required(), false, 1, 1, test.skyAccess(), SpongeGameTests.function(instance, method));
    }

    private static Consumer<GameTestHelper> function(final Object instance, final Method method) {
        final MethodHandle handle;
        try {
            method.setAccessible(true);
            handle = MethodHandles.lookup().unreflect(method).bindTo(instance);
        } catch (final IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        return helper -> {
            try {
                handle.invoke(helper);
            } catch (final RuntimeException | Error e) {
                throw e;
            } catch (final Throwable t) {
                throw new RuntimeException(t);
            }
        };
    }

    // Resolved once, when GameTestRegistry is first loaded; every plugin is in the game layer by then
    private static final class Holder {
        static final List<Class<?>> CLASSES = SpongeGameTests.scan();
        static final List<TestFunction> ALL = Holder.CLASSES.stream().flatMap(SpongeGameTests::tests).toList();
        static final Map<String, Consumer<ServerLevel>> BEFORE_BATCH = new HashMap<>();
        static final Map<String, Consumer<ServerLevel>> AFTER_BATCH = new HashMap<>();

        static {
            for (final Class<?> type : Holder.CLASSES) {
                final Class<? extends GameTestEnvironment> environment = type.getAnnotation(GameTestGroup.class).environment();
                final Optional<Method> test = Arrays.stream(type.getDeclaredMethods()).filter(SpongeGameTests::isTest).findFirst();
                if (environment != GameTestEnvironment.None.class && test.isPresent()) {
                    // A group's tests share its batch name
                    final String batch = SpongeGameTests.group(test.get());
                    final GameTestEnvironment instance = SpongeGameTests.instantiate(environment, "Gametest environment");
                    Holder.BEFORE_BATCH.put(batch, level -> instance.setup((ServerWorld) level));
                    Holder.AFTER_BATCH.put(batch, level -> instance.teardown((ServerWorld) level));
                }
            }
        }
    }

    /**
     * Every {@link GameTestGroup} class under the {@link #ROOTS}, read with ASM so that only test classes are loaded.
     * The roots only say where to look: the classes load through the game layer, so each root must be part of a
     * loaded plugin, as a plugin's test output is part of the plugin under test.
     *
     * <p>Sponge's own roots name both Gradle's and IntelliJ's output, and only the output of the build that launched
     * the game is on its classpath, which the dev launch reads its own classes from. The other one may be missing or
     * stale, so it is skipped.</p>
     */
    private static List<Class<?>> scan() {
        final @Nullable String roots = System.getProperty(SpongeGameTests.ROOTS);
        if (roots == null || roots.isBlank()) {
            throw new IllegalStateException("No gametest roots: the build passes -D" + SpongeGameTests.ROOTS + "=[<plugin id>=]<path>&<path>;...");
        }
        final Set<Path> classpath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
            .map(entry -> Path.of(entry).toAbsolutePath().normalize())
            .collect(Collectors.toSet());
        final Set<Class<?>> found = new LinkedHashSet<>();
        boolean ownRoots = false;
        boolean ownRootOnClasspath = false;
        for (final String entry : roots.split(";")) {
            final int equals = entry.indexOf('=');
            final String prefix = equals < 0 ? "" : entry.substring(0, equals);
            // A path may hold '=', but a plugin id never holds a path separator
            final @Nullable String owner = prefix.isEmpty() || prefix.indexOf('/') >= 0 || prefix.indexOf('\\') >= 0 ? null : prefix;
            for (final String path : (owner == null ? entry : entry.substring(equals + 1)).split("&")) {
                if (path.isEmpty()) {
                    continue;
                }
                final Path root = Path.of(path);
                if (owner == null) {
                    ownRoots = true;
                    if (!classpath.contains(root.toAbsolutePath().normalize())) {
                        SpongeGameTests.LOGGER.debug("Skipping gametest root {}, which is not on the classpath", root);
                        continue;
                    }
                    ownRootOnClasspath = true;
                }
                SpongeGameTests.LOGGER.debug("Scanning gametest root {}", root);
                SpongeGameTests.scan(root, owner, found);
            }
        }
        if (ownRoots && !ownRootOnClasspath) {
            throw new IllegalStateException("None of Sponge's gametest roots is on the classpath: " + roots);
        }
        SpongeGameTests.LOGGER.debug("Classpath of the gametest scan: {}", classpath);
        return List.copyOf(found);
    }

    private static void scan(final Path path, final @Nullable String owner, final Set<Class<?>> found) {
        if (Files.isDirectory(path)) {
            SpongeGameTests.scanRoot(path, owner, found);
        } else if (Files.isRegularFile(path)) {
            try (final FileSystem jar = FileSystems.newFileSystem(path)) {
                SpongeGameTests.scanRoot(jar.getPath("/"), owner, found);
            } catch (final IOException e) {
                throw new UncheckedIOException("Opening " + path + " for gametests", e);
            }
        }
        // A root that isn't there holds no tests: a source set with nothing in it is never compiled
    }

    private static void scanRoot(final Path root, final @Nullable String owner, final Set<Class<?>> found) {
        try (final Stream<Path> files = Files.walk(root)) {
            for (final Path file : files.filter(file -> file.toString().endsWith(".class")).toList()) {
                final String name = root.relativize(file).toString().replace(root.getFileSystem().getSeparator(), "/");
                if (name.startsWith("META-INF/") || name.equals("module-info.class")) {
                    continue;
                }
                try (final InputStream in = Files.newInputStream(file)) {
                    if (SpongeGameTests.isGroup(in)) {
                        // One loader serves the whole game layer, so this one reaches every plugin's classes
                        final Class<?> type = Class.forName(name.substring(0, name.length() - ".class".length()).replace('/', '.'), false, SpongeGameTests.class.getClassLoader());
                        if (owner != null) {
                            SpongeGameTests.OWNERS.put(type, owner);
                        }
                        found.add(type);
                    }
                }
            }
        } catch (final IOException e) {
            throw new UncheckedIOException("Scanning " + root + " for gametests", e);
        } catch (final ClassNotFoundException e) {
            throw new IllegalStateException("Gametest class under " + root + " is not in a loaded plugin", e);
        }
    }

    private static boolean isGroup(final InputStream in) throws IOException {
        final boolean[] group = new boolean[1];
        new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public AnnotationVisitor visitAnnotation(final String descriptor, final boolean visible) {
                group[0] |= SpongeGameTests.GROUP.equals(descriptor);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return group[0];
    }

    private SpongeGameTests() {
    }
}
