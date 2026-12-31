package me.ros;

import com.sun.source.tree.*;
import com.sun.source.util.*;

import javax.tools.*;

import java.net.URI;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class ScriptSandbox {

    private ScriptSandbox() {}

    // =====================================================
    // SANDBOX RESOURCE LIMITS (REMOVED)
    // =====================================================

    // MAX_SOURCE, MAX_WORK and MAX_LOG limits have been removed.
    // Scripts have no size, execution or log caps.

    // =====================================================
    // EDITOR AUTOCOMPLETE API
    // =====================================================

    static final String[] SONG_MEMBERS = {
            "name",
            "bpm",
            "key",
            "style",
            "seed",
            "masterGain",
            "reverb",
            "delay",
            "swing",
            "width",
            "lengthTicks", "lengthPPQ", "resizePPQ(", "note(",
            "lanes",
            "resize(",
            "clearNotes()",
            "generate(",
            "addTrack(",
            "removeTrack("
    };

    static final String[] LANE_MEMBERS = {
            "name",
            "type",
            "gain",
            "pan",
            "cutoff",
            "resonance",
            "drive",
            "soundEngine",
            "waveform",
            "sub",
            "detune",
            "modulation",
            "attack",
            "decay",
            "sustain",
            "release",
            "sampleRootMidi",
            "rule",
            "density",
            "mute",
            "sample",
            "presetId",
            "steps",
            "velocity",
            "gate"
    };

    // =====================================================
    // ALLOWED LANGUAGE FEATURES
    // =====================================================

    private static final Set<String> TYPES = Set.of(
            "int",
            "boolean",
            "String",
            "Song.Lane",
            "var"
    );

    private static final Set<String> CALLS = Set.of(
            "note", "resizePPQ", "resize",
            "clearNotes",
            "generate",
            "addTrack",
            "removeTrack"
    );

    private static final Set<String> STATIC_CALLS = Set.of(
            "Arrays.fill",
            "System.out.println",
            "System.err.println",
            "Math.min",
            "Math.max",
            "Math.abs",
            "Song.midiFor",
            "Song.noteName"
    );

    private static final Set<Tree.Kind> SYNTAX = EnumSet.of(

            Tree.Kind.BLOCK,
            Tree.Kind.VARIABLE,
            Tree.Kind.MODIFIERS,
            Tree.Kind.PRIMITIVE_TYPE,

            Tree.Kind.EXPRESSION_STATEMENT,
            Tree.Kind.IF,
            Tree.Kind.FOR_LOOP,
            Tree.Kind.WHILE_LOOP,

            Tree.Kind.BREAK,
            Tree.Kind.CONTINUE,
            Tree.Kind.RETURN,
            Tree.Kind.EMPTY_STATEMENT,

            Tree.Kind.IDENTIFIER,
            Tree.Kind.MEMBER_SELECT,
            Tree.Kind.ARRAY_ACCESS,

            Tree.Kind.INT_LITERAL,
            Tree.Kind.BOOLEAN_LITERAL,
            Tree.Kind.STRING_LITERAL,

            Tree.Kind.PARENTHESIZED,
            Tree.Kind.METHOD_INVOCATION,

            Tree.Kind.ASSIGNMENT,
            Tree.Kind.PLUS_ASSIGNMENT,
            Tree.Kind.MINUS_ASSIGNMENT,
            Tree.Kind.MULTIPLY_ASSIGNMENT,
            Tree.Kind.DIVIDE_ASSIGNMENT,
            Tree.Kind.REMAINDER_ASSIGNMENT,

            Tree.Kind.PLUS,
            Tree.Kind.MINUS,
            Tree.Kind.MULTIPLY,
            Tree.Kind.DIVIDE,
            Tree.Kind.REMAINDER,

            Tree.Kind.LESS_THAN,
            Tree.Kind.LESS_THAN_EQUAL,
            Tree.Kind.GREATER_THAN,
            Tree.Kind.GREATER_THAN_EQUAL,

            Tree.Kind.EQUAL_TO,
            Tree.Kind.NOT_EQUAL_TO,

            Tree.Kind.CONDITIONAL_AND,
            Tree.Kind.CONDITIONAL_OR,

            Tree.Kind.UNARY_MINUS,
            Tree.Kind.UNARY_PLUS,
            Tree.Kind.LOGICAL_COMPLEMENT,

            Tree.Kind.PREFIX_INCREMENT,
            Tree.Kind.PREFIX_DECREMENT,
            Tree.Kind.POSTFIX_INCREMENT,
            Tree.Kind.POSTFIX_DECREMENT,

            Tree.Kind.CONDITIONAL_EXPRESSION
    );

    // =====================================================
    // PARSED PROGRAM
    // =====================================================

    private record Program(
            CompilationUnitTree unit,
            SourcePositions positions,
            BlockTree body
    ) {

        IllegalArgumentException error(
                Tree node,
                String message
        ) {

            long pos = positions.getStartPosition(
                    unit,
                    node
            );

            long line = pos < 0
                    ? 1
                    : unit.getLineMap().getLineNumber(pos);

            return new IllegalArgumentException(
                    "Line " + line + ": " + message
            );
        }
    }

    // =====================================================
    // SAFE JAVA SYNTAX PARSING
    //
    // Javac is used only as a parser.
    // No compilation, code generation, class loading,
    // annotation processing or script execution occurs here.
    // =====================================================

    private static Program parse(String source)
            throws Exception {

        if (source.isBlank()) {

            throw new IllegalArgumentException(
                    "Script must not be empty."
            );
        }

        JavaCompiler compiler =
                ToolProvider.getSystemJavaCompiler();

        if (compiler == null) {
            throw new IllegalStateException(
                    "Run RaveOS using a full JDK 21+."
            );
        }

        var diagnostics =
                new DiagnosticCollector<JavaFileObject>();

        var input = new SimpleJavaFileObject(
                URI.create("string:///ProjectScript.java"),
                JavaFileObject.Kind.SOURCE
        ) {

            @Override
            public CharSequence getCharContent(
                    boolean ignore
            ) {
                return source;
            }
        };

        try (var manager =
                     compiler.getStandardFileManager(
                             diagnostics,
                             Locale.ROOT,
                             null
                     )) {

            JavacTask task = (JavacTask) compiler.getTask(
                    null,
                    manager,
                    diagnostics,
                    List.of("-proc:none"),
                    null,
                    List.of(input)
            );

            CompilationUnitTree unit =
                    task.parse().iterator().next();

            // Reject parsing errors.

            for (var d : diagnostics.getDiagnostics()) {
                if (d.getKind() == Diagnostic.Kind.ERROR) {

                    throw new IllegalArgumentException(
                            "Line "
                                    + d.getLineNumber()
                                    + ": "
                                    + d.getMessage(Locale.ROOT)
                    );
                }
            }

            // ---------------------------------------------
            // Package validation
            // ---------------------------------------------

            if (!"me.ros".equals(
                    String.valueOf(unit.getPackageName())
            ) || !unit.getPackageAnnotations().isEmpty()) {

                throw new IllegalArgumentException(
                        "Use package me.ros;"
                );
            }

            // ---------------------------------------------
            // Import validation
            //
            // Legacy Path imports are accepted for source
            // compatibility, but no Path object is exposed.
            // ---------------------------------------------

            for (ImportTree i : unit.getImports()) {
                if (i.isStatic()
                        || !Set.of(
                        "java.util.*",
                        "java.util.Arrays",
                        "java.nio.file.*",
                        "java.nio.file.Path"
                ).contains(
                        i.getQualifiedIdentifier().toString()
                )) {

                    throw new IllegalArgumentException(
                            "Unsupported import: "
                                    + i.getQualifiedIdentifier()
                    );
                }
            }

            // ---------------------------------------------
            // Validate the single script entry point.
            // ---------------------------------------------

            if (unit.getTypeDecls().size() != 1

                    || !(unit.getTypeDecls().getFirst()
                    instanceof ClassTree c)

                    || c.getKind() != Tree.Kind.CLASS

                    || !c.getSimpleName()
                    .contentEquals("ProjectScript")

                    || c.getMembers().size() != 1

                    || !(c.getMembers().getFirst()
                    instanceof MethodTree m)

                    || !m.getName().contentEquals("run")

                    || m.getBody() == null

                    || !"void".equals(
                    String.valueOf(m.getReturnType())
            )

                    || m.getParameters().isEmpty()

                    || m.getParameters().size() > 2

                    || !m.getParameters().getFirst()
                    .getName().contentEquals("song")

                    || !"Song".equals(
                    m.getParameters().getFirst()
                            .getType().toString()
            )) {

                throw new IllegalArgumentException(
                        "Use the ProjectScript class and "
                                + "run(Song song) entry point "
                                + "from the example."
                );
            }

            // Legacy second parameter may be declared,
            // but is never bound or exposed.

            if (m.getParameters().size() == 2) {
                var p = m.getParameters().get(1);

                if (!p.getName().contentEquals("projectDir")

                        || !Set.of(
                        "Path",
                        "java.nio.file.Path"
                ).contains(
                        p.getType().toString()
                )) {

                    throw new IllegalArgumentException(
                            "The only optional legacy parameter is "
                                    + "Path projectDir "
                                    + "(unavailable in the sandbox)."
                    );
                }
            }

            Program program = new Program(
                    unit,
                    Trees.instance(task).getSourcePositions(),
                    m.getBody()
            );

            // ---------------------------------------------
            // Walk and validate every node in the body,
            // including code in branches that never run.
            // ---------------------------------------------

            new TreeScanner<Void, Void>() {

                int depth;
                int nodes;

                @Override
                public Void scan(Tree t, Void p) {
                    if (t == null) {
                        return null;
                    }

                    // Complexity limits (depth and node count) removed.
                    ++depth;
                    ++nodes;

                    try {
                        if (!SYNTAX.contains(t.getKind())) {

                            throw program.error(
                                    t,
                                    "Unsupported syntax: "
                                            + t.getKind()
                            );
                        }

                        // Local variables cannot contain arbitrary
                        // Java objects or unbounded collections.

                        if (t instanceof VariableTree v

                                && (!TYPES.contains(localType(v))

                                || !v.getModifiers()
                                .getFlags().isEmpty()

                                || !v.getModifiers()
                                .getAnnotations().isEmpty()

                                || v.getInitializer() == null)) {

                            throw program.error(
                                    t,
                                    "Use an initialized int, boolean, "
                                            + "String, Song.Lane or var local."
                            );
                        }

                        // All method invocations must match
                        // the supported scripting API.

                        if (t instanceof MethodInvocationTree call) {

                            var target = call.getMethodSelect();

                            if (!call.getTypeArguments().isEmpty()

                                    || !(target
                                    instanceof MemberSelectTree select)

                                    || !(STATIC_CALLS.contains(
                                    target.toString()
                            ) || CALLS.contains(
                                    select.getIdentifier().toString()
                            ))) {

                                throw program.error(
                                        t,
                                        "This method is not available "
                                                + "in the sandbox."
                                );
                            }
                        }

                        if ((t instanceof BreakTree b
                                && b.getLabel() != null)

                                || (t instanceof ContinueTree k
                                && k.getLabel() != null)

                                || (t instanceof ReturnTree r
                                && r.getExpression() != null)) {

                            throw program.error(
                                    t,
                                    "Only unlabelled break, continue "
                                            + "and bare return are supported."
                            );
                        }

                        return super.scan(t, p);

                    } finally {
                        depth--;
                    }
                }

            }.scan(program.body(), null);

            return program;

        } catch (StackOverflowError e) {

            throw new IllegalArgumentException(
                    "Script nesting is too deep."
            );
        }
    }

    private static String localType(VariableTree v) {
        return v.getType() == null
                ? "var"
                : v.getType().toString();
    }

    // =====================================================
    // LIVE SYNTAX CHECK
    // =====================================================

    static void check(String source) throws Exception {
        parse(source);
    }

    // =====================================================
    // EXECUTION ENTRY POINT
    // =====================================================

    record Result(
            Song song,
            String output
    ) {}

    static Result run(
            String source,
            Song original,
            AtomicBoolean stop
    ) throws Exception {

        Program p = parse(source);

        // Scripts receive only an independent song copy.
        // They never receive the live Studio song.

        VM vm = new VM(
                p,
                original.copy(),
                stop
        );

        Flow flow = vm.statement(p.body());

        if (flow == Flow.BREAK
                || flow == Flow.CONTINUE) {

            throw p.error(
                    p.body(),
                    "Loop control outside a loop."
            );
        }

        vm.spend(1);

        return new Result(
                vm.song,
                vm.log.toString()
        );
    }

    // =====================================================
    // INTERNAL CONTROL FLOW
    // =====================================================

    private enum Flow {
        NEXT,
        BREAK,
        CONTINUE,
        RETURN
    }

    // =====================================================
    // RESTRICTED NOTE ARRAY
    //
    // Every write is validated against the permitted range.
    // =====================================================

    // Array syntax is a view onto the step notes, never a second score.
    private record Notes(Song.Lane lane, String field, int min, int max) {
        int size() { return (lane.pattern.length + Project.STEP - 1) / Project.STEP; }
        int get(int i) {
            return switch (field) {
                case "steps" -> lane.degree(i);
                case "velocity" -> lane.velocity(i);
                default -> lane.gate(i);
            };
        }
        void set(int i, int v) {
            switch (field) {
                case "steps" -> lane.degree(i, v);
                case "velocity" -> lane.velocity(i, v);
                default -> lane.gate(i, v);
            }
        }
    }

    private interface Ref {

        Object get();

        void set(Object value);
    }

    // =====================================================
    // FIELD ACCESS RULES
    // =====================================================

    private record Rule(
            int min,
            int max,
            boolean writable
    ) {}

    private static Rule rw(int min, int max) {
        return new Rule(min, max, true);
    }

    private static Rule ro() {
        return new Rule(0, 0, false);
    }

    // Explicit Song field allowlist.

    private static final Map<String, Rule> SONG =
            Map.ofEntries(

                    Map.entry("name", rw(1, 80)),

                    Map.entry("bpm", rw(60, 220)),

                    Map.entry("key", rw(0, 11)),

                    Map.entry(
                            "style",
                            rw(0, Song.STYLES.length - 1)
                    ),

                    Map.entry(
                            "seed",
                            rw(
                                    Integer.MIN_VALUE,
                                    Integer.MAX_VALUE
                            )
                    ),

                    Map.entry("masterGain", rw(0, 100)),
                    Map.entry("reverb", rw(0, 100)),
                    Map.entry("delay", rw(0, 100)),
                    Map.entry("swing", rw(0, 60)),
                    Map.entry("width", rw(0, 150)),

                    Map.entry("lengthTicks", ro()),
                    Map.entry("lanes", ro())
            );

    // Explicit Song.Lane field allowlist.

    private static final Map<String, Rule> LANE =
            Map.ofEntries(

                    Map.entry("name", rw(1, 64)),
                    Map.entry("type", ro()),

                    Map.entry("gain", rw(0, 100)),
                    Map.entry("pan", rw(-100, 100)),
                    Map.entry("cutoff", rw(80, 18000)),

                    Map.entry("resonance", rw(0, 100)),
                    Map.entry("drive", rw(0, 100)),

                    Map.entry(
                            "soundEngine",
                            rw(0, Song.SOUND_ENGINES.length - 1)
                    ),

                    Map.entry(
                            "waveform",
                            rw(0, Song.WAVEFORMS.length - 1)
                    ),

                    Map.entry("sub", rw(0, 100)),
                    Map.entry("detune", rw(0, 100)),
                    Map.entry("modulation", rw(0, 100)),

                    Map.entry("attack", rw(0, 100)),
                    Map.entry("decay", rw(0, 100)),
                    Map.entry("sustain", rw(0, 100)),
                    Map.entry("release", rw(0, 100)),

                    Map.entry("sampleRootMidi", rw(24, 96)),

                    Map.entry(
                            "rule",
                            rw(0, Song.RULES.length - 1)
                    ),

                    Map.entry("density", rw(1, 16)),
                    Map.entry("mute", rw(0, 1)),

                    // Sample and library references cannot be changed
                    // by scripts.

                    Map.entry("sample", ro()),
                    Map.entry("presetId", ro()),

                    // Arrays cannot be replaced. Only validated
                    // elements can be edited.

                    Map.entry("steps", ro()),
                    Map.entry("velocity", ro()),
                    Map.entry("gate", ro())
            );

    // =====================================================
    // VALUE VALIDATION
    // =====================================================

    private static int number(Object x) {
        if (x instanceof Integer i) {
            return i;
        }

        throw new IllegalArgumentException(
                "Expected int."
        );
    }

    private static boolean bool(Object x) {
        if (x instanceof Boolean b) {
            return b;
        }

        throw new IllegalArgumentException(
                "Expected boolean."
        );
    }

    private static int range(
            Object x,
            int lo,
            int hi
    ) {
        int n = number(x);

        if (n < lo || n > hi) {
            throw new IllegalArgumentException(
                    "Value must be between "
                            + lo
                            + " and "
                            + hi
                            + "."
            );
        }

        return n;
    }

    private static String printable(Object x) {
        if (x instanceof String s) {
            return s;
        }

        if (x instanceof Integer
                || x instanceof Boolean) {

            return x.toString();
        }

        throw new IllegalArgumentException(
                "Only int, boolean and String values can be printed."
        );
    }

    private static String type(Object x) {
        if (x instanceof Integer) {
            return "int";
        }

        if (x instanceof Boolean) {
            return "boolean";
        }

        if (x instanceof String) {
            return "String";
        }

        if (x instanceof Song.Lane) {
            return "Song.Lane";
        }

        throw new IllegalArgumentException(
                "Unsupported local variable value."
        );
    }

    // =====================================================
    // TYPED LOCAL VARIABLE
    // =====================================================

    private static final class Cell implements Ref {

        final String type;

        Object value;

        Cell(String type, Object value) {
            this.type = type.equals("var")
                    ? type(value)
                    : type;

            set(value);
        }

        @Override
        public Object get() {
            return value;
        }

        @Override
        public void set(Object value) {
            if (!type.equals(type(value))) {

                throw new IllegalArgumentException(
                        "Expected " + type + "."
                );
            }

            this.value = value;
        }
    }

    // =====================================================
    // RESTRICTED SCRIPT VIRTUAL MACHINE
    // =====================================================

    private static final class VM {

        final Program p;
        final Song song;
        final AtomicBoolean stop;

        final long start = System.nanoTime();

        final Deque<Map<String, Cell>> scopes =
                new ArrayDeque<>();

        final StringBuilder log =
                new StringBuilder();

        long work;

        VM(
                Program p,
                Song song,
                AtomicBoolean stop
        ) {
            this.p = p;
            this.song = song;
            this.stop = stop;
        }

        // =================================================
        // CPU AND EXECUTION BUDGET
        // =================================================

        void spend(long n) {
            if (stop.get()
                    || Thread.currentThread().isInterrupted()) {

                throw new IllegalArgumentException(
                        "Script stopped."
                );
            }

            // No execution budget or time limit.
        }

        // =================================================
        // VARIABLE SCOPE MANAGEMENT
        // =================================================

        Cell local(String name) {
            for (var scope : scopes) {
                if (scope.containsKey(name)) {
                    return scope.get(name);
                }
            }

            throw new IllegalArgumentException(
                    "Unknown local: " + name
            );
        }

        Flow scoped(StatementTree t) {
            scopes.push(new HashMap<>());

            try {
                return statement(t);

            } finally {
                scopes.pop();
            }
        }

        // =================================================
        // STATEMENT INTERPRETER
        // =================================================

        Flow statement(StatementTree t) {
            try {
                spend(1);

                return switch (t.getKind()) {

                    // -------------------------------------
                    // Code block
                    // -------------------------------------

                    case BLOCK -> {
                        scopes.push(new HashMap<>());

                        try {
                            Flow flow = Flow.NEXT;

                            for (var s :
                                    ((BlockTree) t).getStatements()) {

                                flow = statement(s);

                                if (flow != Flow.NEXT) {
                                    break;
                                }
                            }

                            yield flow;

                        } finally {
                            scopes.pop();
                        }
                    }

                    // -------------------------------------
                    // Variable declaration
                    // -------------------------------------

                    case VARIABLE -> {
                        var v = (VariableTree) t;

                        String name = v.getName().toString();

                        if (Set.of(
                                "song",
                                "projectDir",
                                "System",
                                "Math",
                                "Arrays",
                                "Song"
                        ).contains(name)

                                || scopes.stream()
                                .anyMatch(s -> s.containsKey(name))) {

                            throw new IllegalArgumentException(
                                    "Invalid or duplicate local: "
                                            + name
                            );
                        }

                        scopes.peek().put(
                                name,
                                new Cell(
                                        localType(v),
                                        eval(v.getInitializer())
                                )
                        );

                        yield Flow.NEXT;
                    }

                    // -------------------------------------
                    // Expression
                    // -------------------------------------

                    case EXPRESSION_STATEMENT -> {

                        eval(
                                ((ExpressionStatementTree) t)
                                        .getExpression()
                        );

                        yield Flow.NEXT;
                    }

                    // -------------------------------------
                    // If / else
                    // -------------------------------------

                    case IF -> {
                        var s = (IfTree) t;

                        var branch = bool(
                                eval(s.getCondition())
                        )

                                ? s.getThenStatement()

                                : s.getElseStatement();

                        yield branch == null
                                ? Flow.NEXT
                                : scoped(branch);
                    }

                    // -------------------------------------
                    // While loop
                    // -------------------------------------

                    case WHILE_LOOP -> {
                        var loop = (WhileLoopTree) t;

                        while (bool(
                                eval(loop.getCondition())
                        )) {

                            spend(1);

                            Flow f = scoped(
                                    loop.getStatement()
                            );

                            if (f == Flow.RETURN) {
                                yield f;
                            }

                            if (f == Flow.BREAK) {
                                break;
                            }
                        }

                        yield Flow.NEXT;
                    }

                    // -------------------------------------
                    // For loop
                    // -------------------------------------

                    case FOR_LOOP -> {
                        var loop = (ForLoopTree) t;

                        scopes.push(new HashMap<>());

                        try {
                            for (var init :
                                    loop.getInitializer()) {

                                statement(init);
                            }

                            while (
                                    loop.getCondition() == null

                                            || bool(
                                            eval(loop.getCondition())
                                    )
                            ) {

                                spend(1);

                                Flow f = scoped(
                                        loop.getStatement()
                                );

                                if (f == Flow.RETURN) {
                                    yield f;
                                }

                                if (f == Flow.BREAK) {
                                    break;
                                }

                                for (var update :
                                        loop.getUpdate()) {

                                    statement(update);
                                }
                            }

                            yield Flow.NEXT;

                        } finally {
                            scopes.pop();
                        }
                    }

                    case BREAK -> Flow.BREAK;

                    case CONTINUE -> Flow.CONTINUE;

                    case RETURN -> Flow.RETURN;

                    case EMPTY_STATEMENT -> Flow.NEXT;

                    default -> throw new IllegalArgumentException(
                            "Unsupported statement."
                    );
                };

            } catch (RuntimeException e) {
                throw located(t, e);
            }
        }

        // =================================================
        // SOURCE LOCATION ERROR REPORTING
        // =================================================

        RuntimeException located(
                Tree t,
                RuntimeException e
        ) {
            if (e.getMessage() != null
                    && e.getMessage().startsWith("Line ")) {

                return e;
            }

            return p.error(
                    t,
                    Objects.toString(
                            e.getMessage(),
                            e.getClass().getSimpleName()
                    )
            );
        }

        // =================================================
        // RESTRICTED FIELD ACCESS
        //
        // Reflection here is trusted interpreter internals.
        // The script cannot access Field, Class, Method,
        // reflection APIs or arbitrary receiver classes.
        // =================================================

        Ref field(
                Object object,
                String name
        ) {

            Map<String, Rule> fields =
                    object instanceof Song

                            ? SONG

                            : object instanceof Song.Lane

                            ? LANE

                            : Map.of();

            // Array lengths are read-only.

            if (name.equals("length")
                    && object instanceof Notes n) {

                return readOnly(n.size());
            }

            if (name.equals("length")
                    && object instanceof Song.Lane[] a) {

                return readOnly(a.length);
            }

            if (object instanceof Song s) {
                if (name.equals("lengthTicks")) return readOnly(s.steps());
                if (name.equals("lengthPPQ")) return readOnly(s.lengthPPQ);
            }
            if (object instanceof Song.Lane lane) {
                if (name.equals("steps")) return readOnly(new Notes(lane, name, 0, 8));
                if (name.equals("velocity")) return readOnly(new Notes(lane, name, 1, 127));
                if (name.equals("gate")) return readOnly(new Notes(lane, name, 1, 32));
            }
            Rule rule = fields.get(name);

            if (rule == null) {
                throw new IllegalArgumentException(
                        "Field unavailable: " + name
                );
            }

            try {
                // Only these two explicitly allowed classes
                // can reach reflection.

                Field f = (
                        object instanceof Song
                                ? Song.class
                                : Song.Lane.class
                ).getDeclaredField(name);

                return new Ref() {

                    @Override
                    public Object get() {
                        try {
                            Object value = f.get(object);

                            return value;

                        } catch (IllegalAccessException e) {

                            throw new IllegalStateException(e);
                        }
                    }

                    @Override
                    public void set(Object x) {
                        if (!rule.writable) {

                            throw new IllegalArgumentException(
                                    name + " is read-only."
                            );
                        }

                        try {
                            if (f.getType() == int.class) {

                                f.setInt(
                                        object,
                                        range(
                                                x,
                                                rule.min,
                                                rule.max
                                        )
                                );

                            } else if (
                                    f.getType() == boolean.class
                            ) {

                                f.setBoolean(
                                        object,
                                        bool(x)
                                );

                            } else if (
                                    f.getType() == String.class

                                            && x instanceof String s

                                            && !s.isBlank()

                                            && s.length() <= rule.max

                                            && s.codePoints().noneMatch(
                                            Character::isISOControl
                                    )
                            ) {

                                f.set(object, s);

                            } else {

                                throw new IllegalArgumentException(
                                        "Invalid value for "
                                                + name
                                                + "."
                                );
                            }

                        } catch (IllegalAccessException e) {

                            throw new IllegalStateException(e);
                        }
                    }
                };

            } catch (NoSuchFieldException e) {

                throw new IllegalStateException(e);
            }
        }

        Ref readOnly(Object x) {
            return new Ref() {

                @Override
                public Object get() {
                    return x;
                }

                @Override
                public void set(Object value) {
                    throw new IllegalArgumentException(
                            "Read-only value."
                    );
                }
            };
        }

        // =================================================
        // VARIABLE AND ARRAY REFERENCES
        // =================================================

        Ref ref(ExpressionTree t) {
            spend(1);

            if (t instanceof ParenthesizedTree a) {

                return ref(a.getExpression());
            }

            if (t instanceof IdentifierTree a) {

                return local(
                        a.getName().toString()
                );
            }

            if (t instanceof MemberSelectTree a) {

                return field(
                        eval(a.getExpression()),
                        a.getIdentifier().toString()
                );
            }

            if (t instanceof ArrayAccessTree a) {

                Object base = eval(a.getExpression());

                int i = number(eval(a.getIndex()));

                if (base instanceof Song.Lane[] lanes) {

                    return readOnly(
                            lanes[
                                    range(
                                            i,
                                            0,
                                            lanes.length - 1
                                    )
                                    ]
                    );
                }

                if (base instanceof Notes n) {

                    range(
                            i,
                            0,
                            n.size() - 1
                    );

                    return new Ref() {

                        @Override
                        public Object get() {
                            return n.get(i);
                        }

                        @Override
                        public void set(Object x) {
                            n.set(i, range(x, n.min, n.max));
                        }
                    };
                }
            }

            throw new IllegalArgumentException(
                    "Not an accessible variable or array element."
            );
        }

        // =================================================
        // EXPRESSION INTERPRETER
        // =================================================

        Object eval(ExpressionTree t) {
            try {
                spend(1);

                // -----------------------------------------
                // Literal values
                // -----------------------------------------

                if (t instanceof LiteralTree a) {

                    Object v = a.getValue();

                    // String length limit removed.
                    return v;
                }

                if (t instanceof ParenthesizedTree a) {

                    return eval(a.getExpression());
                }

                // -----------------------------------------
                // Identifier access
                // -----------------------------------------

                if (t instanceof IdentifierTree a) {

                    return a.getName().contentEquals("song")

                            ? song

                            : local(
                            a.getName().toString()
                    ).get();
                }

                // -----------------------------------------
                // Allowlisted Song constants
                // -----------------------------------------

                if (t instanceof MemberSelectTree a

                        && a.getExpression()
                        .toString().equals("Song")) {

                    return switch (
                            a.getIdentifier().toString()
                            ) {

                        case "PPQ" -> Project.PPQ;
                        case "TICKS_PER_BAR" ->
                                Song.TICKS_PER_BAR;

                        case "MAX_TICKS" ->
                                Song.MAX_TICKS;

                        case "MAX_TRACKS" ->
                                Song.MAX_TRACKS;

                        case "ENGINE_ANALOG" ->
                                Song.ENGINE_ANALOG;

                        case "ENGINE_FM" ->
                                Song.ENGINE_FM;

                        case "ENGINE_PLUCK" ->
                                Song.ENGINE_PLUCK;

                        case "ENGINE_SUPERSAW" ->
                                Song.ENGINE_SUPERSAW;

                        case "ENGINE_DRUM" ->
                                Song.ENGINE_DRUM;

                        default ->
                                throw new IllegalArgumentException(
                                        "Unknown Song constant."
                                );
                    };
                }

                // -----------------------------------------
                // Fields and array elements
                // -----------------------------------------

                if (t instanceof MemberSelectTree
                        || t instanceof ArrayAccessTree) {

                    return ref(t).get();
                }

                // -----------------------------------------
                // Assignment
                // -----------------------------------------

                if (t instanceof AssignmentTree a) {

                    Ref r = ref(a.getVariable());

                    Object v = eval(a.getExpression());

                    r.set(v);

                    return v;
                }

                // -----------------------------------------
                // Compound assignment
                // -----------------------------------------

                if (t instanceof CompoundAssignmentTree a) {

                    Ref r = ref(a.getVariable());

                    Object old = r.get();

                    Tree.Kind op = switch (t.getKind()) {

                        case PLUS_ASSIGNMENT ->
                                Tree.Kind.PLUS;

                        case MINUS_ASSIGNMENT ->
                                Tree.Kind.MINUS;

                        case MULTIPLY_ASSIGNMENT ->
                                Tree.Kind.MULTIPLY;

                        case DIVIDE_ASSIGNMENT ->
                                Tree.Kind.DIVIDE;

                        default ->
                                Tree.Kind.REMAINDER;
                    };

                    Object v = binary(
                            op,
                            old,
                            eval(a.getExpression())
                    );

                    r.set(v);

                    return v;
                }

                // -----------------------------------------
                // Binary operations and short circuiting
                // -----------------------------------------

                if (t instanceof BinaryTree a) {

                    Object left = eval(a.getLeftOperand());

                    if (t.getKind()
                            == Tree.Kind.CONDITIONAL_AND) {

                        return bool(left)
                                && bool(
                                eval(a.getRightOperand())
                        );
                    }

                    if (t.getKind()
                            == Tree.Kind.CONDITIONAL_OR) {

                        return bool(left)
                                || bool(
                                eval(a.getRightOperand())
                        );
                    }

                    return binary(
                            t.getKind(),
                            left,
                            eval(a.getRightOperand())
                    );
                }

                // -----------------------------------------
                // Unary operations
                // -----------------------------------------

                if (t instanceof UnaryTree a) {

                    return switch (t.getKind()) {

                        case UNARY_PLUS -> number(
                                eval(a.getExpression())
                        );

                        case UNARY_MINUS -> -number(
                                eval(a.getExpression())
                        );

                        case LOGICAL_COMPLEMENT -> !bool(
                                eval(a.getExpression())
                        );

                        default -> {
                            Ref r = ref(a.getExpression());

                            int old = number(r.get());

                            int v = old + (

                                    t.getKind()
                                            == Tree.Kind.PREFIX_INCREMENT

                                            || t.getKind()
                                            == Tree.Kind.POSTFIX_INCREMENT

                                            ? 1
                                            : -1
                            );

                            r.set(v);

                            yield

                                    t.getKind()
                                            == Tree.Kind.POSTFIX_INCREMENT

                                            || t.getKind()
                                            == Tree.Kind.POSTFIX_DECREMENT

                                            ? old

                                            : v;
                        }
                    };
                }

                // -----------------------------------------
                // Conditional expression
                // -----------------------------------------

                if (t instanceof ConditionalExpressionTree a) {

                    return eval(

                            bool(eval(a.getCondition()))

                                    ? a.getTrueExpression()

                                    : a.getFalseExpression()
                    );
                }

                // -----------------------------------------
                // Restricted API call
                // -----------------------------------------

                if (t instanceof MethodInvocationTree a) {

                    return call(a);
                }

                throw new IllegalArgumentException(
                        "Unsupported expression."
                );

            } catch (RuntimeException e) {

                throw located(t, e);
            }
        }

        // =================================================
        // ARITHMETIC AND LOGICAL OPERATIONS
        // =================================================

        Object binary(
                Tree.Kind op,
                Object a,
                Object b
        ) {

            // String concatenation (no length limit).

            if (op == Tree.Kind.PLUS

                    && (a instanceof String
                    || b instanceof String)) {

                String x = printable(a);

                String y = printable(b);

                return x + y;
            }

            if (op == Tree.Kind.EQUAL_TO
                    || op == Tree.Kind.NOT_EQUAL_TO) {

                boolean eq = Objects.equals(a, b);

                return op == Tree.Kind.EQUAL_TO

                        ? eq

                        : !eq;
            }

            int x = number(a);

            int y = number(b);

            return switch (op) {

                case PLUS -> x + y;

                case MINUS -> x - y;

                case MULTIPLY -> x * y;

                case DIVIDE -> x / y;

                case REMAINDER -> x % y;

                case LESS_THAN -> x < y;

                case LESS_THAN_EQUAL -> x <= y;

                case GREATER_THAN -> x > y;

                case GREATER_THAN_EQUAL -> x >= y;

                default ->
                        throw new IllegalArgumentException(
                                "Unsupported operator."
                        );
            };
        }

        // =================================================
        // METHOD ARGUMENT VALIDATION
        // =================================================

        void arity(
                List<Object> a,
                int n
        ) {
            if (a.size() != n) {

                throw new IllegalArgumentException(
                        "Expected " + n + " arguments."
                );
            }
        }

        // =================================================
        // EXPLICITLY ALLOWLISTED API CALLS
        //
        // These are interpreter implementations.
        // No arbitrary Java method is dynamically invoked.
        // =================================================

        Object call(MethodInvocationTree t) {

            var select =
                    (MemberSelectTree) t.getMethodSelect();

            String target = select.toString();

            Object receiver = STATIC_CALLS.contains(target)

                    ? null

                    : eval(select.getExpression());

            List<Object> a = new ArrayList<>();

            for (var arg : t.getArguments()) {

                a.add(eval(arg));
            }

            // ---------------------------------------------
            // Static helper API
            // ---------------------------------------------

            switch (target) {

                // Sandboxed output. Does not write to the
                // actual System.out or System.err streams.

                case "System.out.println",
                     "System.err.println" -> {

                    arity(a, 1);

                    String s = printable(a.getFirst());

                    // Console output limit removed.
                    log.append(s).append('\n');

                    return null;
                }

                // Validated array fill.

                case "Arrays.fill" -> {

                    arity(a, 2);

                    if (!(a.getFirst() instanceof Notes n)) {

                        throw new IllegalArgumentException(
                                "Expected a note, velocity or gate array."
                        );
                    }

                    spend(n.size());

                    int value = range(a.get(1), n.min, n.max);
                    for (int i = 0; i < n.size(); i++) n.set(i, value);

                    return null;
                }

                case "Math.min", "Math.max" -> {

                    arity(a, 2);

                    int x = number(a.get(0));

                    int y = number(a.get(1));

                    return target.endsWith("min")

                            ? Math.min(x, y)

                            : Math.max(x, y);
                }

                case "Math.abs" -> {

                    arity(a, 1);

                    return Math.abs(
                            number(a.getFirst())
                    );
                }

                case "Song.midiFor" -> {

                    arity(a, 3);

                    if (a.getFirst() != song) {

                        throw new IllegalArgumentException(
                                "Expected song."
                        );
                    }

                    return Song.midiFor(
                            song,
                            range(
                                    a.get(1),
                                    0,
                                    song.lanes.length - 1
                            ),
                            range(
                                    a.get(2),
                                    1,
                                    8
                            )
                    );
                }

                case "Song.noteName" -> {

                    arity(a, 1);

                    return Song.noteName(
                            range(
                                    a.getFirst(),
                                    0,
                                    127
                            )
                    );
                }
            }

            // ---------------------------------------------
            // Song instance methods
            // ---------------------------------------------

            if (receiver != song) {

                throw new IllegalArgumentException(
                        "Only the song API is callable."
                );
            }

            switch (select.getIdentifier().toString()) {

                // -----------------------------------------
                // Resize the arrangement.
                // -----------------------------------------

                case "resizePPQ" -> {
                    arity(a, 1);
                    song.resizePPQ(range(a.getFirst(), 1, Project.MAX));
                }
                case "note" -> {
                    if (a.size() != 5) arity(a, 6);
                    spend(16);
                    song.note(range(a.get(0), 0, song.lanes.length - 1),
                            range(a.get(1), 0, song.lengthPPQ - 1),
                            range(a.get(2), 1, Project.MAX), range(a.get(3), 0, 127),
                            range(a.get(4), 1, 127), a.size() == 6 && bool(a.get(5)));
                }

                case "resize" -> {

                    arity(a, 1);

                    int n = range(
                            a.getFirst(),
                            Song.MIN_TICKS,
                            Song.MAX_TICKS
                    );

                    spend(
                            (long) Math.max(
                                    n,
                                    song.steps()
                            )
                                    * Math.max(
                                    1,
                                    song.lanes.length
                            )
                    );

                    song.resize(n);
                }

                // -----------------------------------------
                // Clear all notes.
                // -----------------------------------------

                case "clearNotes" -> {

                    arity(a, 0);

                    spend(
                            (long) song.steps()
                                    * song.lanes.length
                    );

                    song.clearNotes();
                }

                // -----------------------------------------
                // Generate musical patterns.
                // -----------------------------------------

                case "generate" -> {

                    if (a.isEmpty()) {

                        spend(
                                (long) song.steps()
                                        * song.lanes.length
                                        * 4
                        );

                        song.generate();

                    } else {

                        arity(a, 1);

                        spend(
                                song.steps() * 4L
                        );

                        song.generate(
                                range(
                                        a.getFirst(),
                                        0,
                                        song.lanes.length - 1
                                )
                        );
                    }
                }

                // -----------------------------------------
                // Add a track using a valid instrument type.
                // -----------------------------------------

                case "addTrack" -> {

                    arity(a, 1);

                    spend(
                            song.steps() * 4L
                    );

                    return song.addTrack(
                            range(
                                    a.getFirst(),
                                    0,
                                    Song.TRACKS.length - 1
                            )
                    );
                }

                // -----------------------------------------
                // Remove an existing track.
                // -----------------------------------------

                case "removeTrack" -> {

                    arity(a, 1);

                    spend(song.lanes.length);

                    song.removeTrack(
                            range(
                                    a.getFirst(),
                                    0,
                                    song.lanes.length - 1
                            )
                    );
                }

                default ->

                        throw new IllegalArgumentException(
                                "Unavailable song method."
                        );
            }

            return null;
        }
    }
}
