# TornadoInsight: Unleashing the Power of TornadoVM in IntelliJ IDEA
<img align="left" width="250" height="250" src="etc/figures/TornadoInsight.jpg">

**TornadoInsight** is an open source IntelliJ plugin that makes it easier to develop
[TornadoVM](https://github.com/beehive-lab/TornadoVM) applications. It checks TornadoVM kernels
for unsupported Java features as you type, runs individual kernels on your TornadoVM installation
to show what TornadoVM generates for them, and writes TornadoVM boilerplate for you through live
templates.

TornadoInsight is available on the [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/23309-tornadoinsight):
install it from *Settings | Plugins | Marketplace* in IntelliJ IDEA.

[![JetBrains Marketplace](https://img.shields.io/jetbrains/plugin/v/23309-tornadoinsight?label=JetBrains%20Marketplace)](https://plugins.jetbrains.com/plugin/23309-tornadoinsight)
[![Downloads](https://img.shields.io/jetbrains/plugin/d/23309-tornadoinsight)](https://plugins.jetbrains.com/plugin/23309-tornadoinsight)

The plugin is described in *Dynamic and Static Code Analysis for Java Programs on Heterogeneous
Hardware* (MPLR '25, [doi:10.1145/3759426.3760984](https://doi.org/10.1145/3759426.3760984)).

<br clear="left"/>

## Features

### Static checks
While you edit a TornadoVM kernel (a method with `@Parallel`/`@Reduce` loops, or one that takes a
`KernelContext` or `TileContext`), TornadoInsight underlines the Java features TornadoVM cannot
compile and explains why in a tooltip. It checks the kernel and the helper methods it calls:

| Check | Flags |
|---|---|
| Data type | Variables, fields and parameters of types TornadoVM cannot compile to device code |
| Recursion | Direct and indirect recursion |
| Method throw | `throw`, `try`/`catch` and methods that declare exceptions |
| Assert statement | `assert` statements |
| System call | Native methods, and JDK system, I/O and reflection classes (e.g. `System`, `Thread`, `java.io`) |
| External library | Calls into classes outside the JDK and the TornadoVM API |
| Static TaskGraph | `TaskGraph` instances held in `static` fields |
| Non-void return type | Kernel methods that return a value instead of `void` |
| Unanalysable helper | Calls to helpers that cannot be checked: unresolved, native, or without source |

The checks are listed under *Settings | Editor | Inspections | TornadoVM*, and the **Inspector Guide**
tab of the TornadoVM tool window explains each restriction.

Some problems have a quick fix. Press **Alt+Enter** on:
- an `assert` statement, or a system or native call whose result is not used, to remove it;
- a `throw` statement in a `void` kernel, to remove it;
- a `try` statement, to remove the `try/catch` and keep the body;
- a `throws` clause, to remove it;
- a non-`void` kernel's return type, to make the kernel return `void`.

### Dynamic inspection
Some problems only show up when TornadoVM compiles and runs a kernel. Open the **TornadoVM** tool
window, select one or more of the listed kernels, and click **Run**. TornadoInsight generates a small
test program around each kernel (with test data sized by *Max array size*), compiles it, and runs it
on TornadoVM, which TornadoInsight downloads from Maven Central the first time (see [TornadoVM](#tornadovm)). The **TornadoInsight Console** shows whether the kernel ran and the
kernel code TornadoVM generated for it (e.g. OpenCL C), or the error it hit.

The tool window lists only kernels that pass the static checks.

<img src="https://github.com/user-attachments/assets/9273b26b-92b4-4cbb-8669-ae28717e6afc" alt="A dynamic inspection result: the Run button in the TornadoVM tool window, the generated kernel in the TornadoInsight Console, and the notification with the inspection time" width="800">

### Compilation stages
See how TornadoVM compiles a kernel, one stage at a time: right-click inside the kernel and choose
**Show Compilation Stages**. TornadoInsight starts [tcirviz](https://github.com/mikepapadim/tornadovm-tcirviz),
the explorer for TC, TornadoVM's kernel compiler, and shows it in the **TornadoVM Compiler** tool window: the
bytecode, the TC IR after every pass, the structured IR and the generated CUDA, OpenCL or Metal code. No GPU is needed.

- It shows the file as it is in the editor, unsaved changes included, and opens on the kernel at the caret. Choose
  the action again after an edit, or for another kernel. Project classes the kernel uses must be compiled
  (*Build | Build Project*).
- tcirviz lists the `static void` kernels of the file's main class; on any other kernel the menu item is disabled.
- The buttons beside the page open it in your browser and stop tcirviz. It also stops when the project closes. In
  an IDE without an embedded browser, the page opens in your browser.

It uses the same TornadoVM and project JDK as dynamic inspection (see [TornadoVM](#tornadovm)); an SDK must have the TC compiler
(TornadoVM 8.0.0 or newer). tcirviz itself is not part of the plugin or of TornadoVM: build its jar as its
[README](https://github.com/mikepapadim/tornadovm-tcirviz#install) describes. TornadoInsight looks for it where
`tornado --tcirviz` does: the file `TCIRVIZ_JAR` names, `share/java/tcirviz/tcirviz.jar` in the SDK (where
tcirviz's `./install.sh` puts it), then `build/tcirviz.jar` in `TCIRVIZ_HOME`. Without an SDK, set `TCIRVIZ_JAR`; the IDE must see the
variable, as for [`TORNADOVM_HOME`](#use-a-tornadovm-sdk-instead). A tcirviz jar works only with the TornadoVM versions its
source supports, so build it for the version you use; TornadoInsight says so when they do not match.

### Live templates
TornadoInsight ships live templates that write the TornadoVM boilerplate for you. Type an
abbreviation in a Java editor and press <kbd>Tab</kbd>; then press <kbd>Tab</kbd> again to move
between the fields to fill in. The **Live Templates** tab of the TornadoVM tool window lists them,
with a preview of the code each one inserts.

| Abbreviation | Inserts | Where it works |
|---|---|---|
| `tg` | A `TaskGraph` that transfers inputs, runs a task and transfers outputs back | Inside a method body |
| `tep` | A `TornadoExecutionPlan` for a `TaskGraph`, in a try-with-resources block; adds `throws TornadoExecutionPlanException` to the method (or a `catch` where a method cannot declare it, such as in a lambda) | Inside a method body |
| `tparallel` | A kernel method with a `@Parallel` loop | In a class body |
| `tkernel` | A kernel method that takes a `KernelContext` | In a class body |
| `ttile` | A kernel method that takes a `TileContext` | In a class body (TornadoVM 7.0.0+) |

For example, `tg` inserts:

```java
TaskGraph taskGraph = new TaskGraph("s0")
        .transferToDevice(DataTransferMode.FIRST_EXECUTION, INPUTS)
        .task("t0", CLASS::METHOD, ARGS)
        .transferToHost(DataTransferMode.EVERY_EXECUTION, OUTPUTS);
```

The templates are offered in modules that use the TornadoVM API, and in any Java project when
`TORNADOVM_HOME` points at a TornadoVM SDK. You can edit them in
*Settings | Editor | Live Templates | TornadoVM*.

### AI-assisted transformation (experimental)
In a module that uses the TornadoVM API, right-click a plain Java method and choose
**Tornadify...** (Transform into TornadoVM Kernel (AI)), or press Alt+Enter on its name. It is off until you set up a model in [Configure](#configure).
Once it is on, a brain icon in the gutter marks each method that can be transformed and has a loop of its own (not one
inside a lambda or a nested class); click it to Tornadify the method. `main` gets no icon, but the menu and Alt+Enter
still offer it.
Hide the icon under *Settings | Editor | General | Gutter Icons*. The **Tornadify** button (the same brain icon) in
the toolbar of the *TornadoVM* tool window transforms the method at the caret of the selected editor. Hover over it:
its tooltip names that method, or, while it is disabled, says how to use it, or which `tornado-api` dependency to add.

The IDE must see the TornadoVM API on the module's classpath. If it does not, the menu item is
shown disabled, as **Tornadify (needs tornado-api)**, and its description says which version to add. Add the
`tornado-api` dependency for your project JDK to your `pom.xml` and reload the Maven project:

```xml
<dependency>
  <groupId>io.github.beehive-lab</groupId>
  <artifactId>tornado-api</artifactId>
  <!-- JDK 21: 8.2.0-jdk21; JDK 22 and newer: 8.2.0-jdk22plus -->
  <version>8.2.0-jdk22plus</version>
</dependency>
```

A dialog first asks which TornadoVM API to transform it into:
- **Readable: Loop Parallel API**: the method's loops, with `@Parallel` on the independent ones
  (and `@Reduce` for reductions). The kernel still runs as plain Java when called directly.
- **Kernel API**: a `KernelContext` kernel with explicit threads, work-groups, local memory and
  barriers. It declares its launch grid in comments at the start of its body (`// grid: n` and
  optionally `// local: 16`); the preview says how to launch it with a `GridScheduler`. A kernel
  without a `// local:` work-group size gets one: 16 in 1D, 16 × 16 in 2D, 8 × 8 × 4 in 3D, added
  to its comments, so that it is checked, timed and applied with the same size (left to the
  driver, it can make the kernel several times slower). The grid is then rounded up to a multiple
  of it, so the kernel must compare each thread index with its bound; one that does not goes back
  to the model.
- **Tile API**: a `TileContext` kernel that works on whole tiles of elements. It needs TornadoVM
  7.0.0 or newer, a method whose arrays are TornadoVM arrays (`FloatArray`, `IntArray`, ...), and
  an NVIDIA GPU as TornadoVM's default device, with the CUDA backend.
- **Fastest (measured)**: transforms the method into each API it can, runs and times each verified
  kernel on arrays of the size you choose (1M elements by default) and recommends one. The Loop
  Parallel kernel is recommended unless another is faster by more than a threshold (20% by
  default). The table shows the grid and work-group size TornadoVM launched each kernel with. It
  can take several minutes and makes up to three model requests per API.

An API the project cannot use is not offered, and the dialog says why: for example, a TornadoVM
API without `TileContext`.

TornadoInsight checks each answer: it must parse, its names must resolve, it must keep the
method's parameters (plus one result parameter if the method returns a value), be `static` and
`void`, and pass the static checks above. A `@Parallel` placed on the method instead of the loop is
moved to the loop. Problems go back to the model, for up to three answers. An answer cut off at the
output limit is reported as such, not sent back to the model.

TornadoVM does not check that a loop's iterations are independent: a `@Parallel` loop or kernel
whose iterations depend on each other (such as `y[i] = a * x[i] + y[i - 1]`) runs, but computes
wrong results. The model is asked to answer that such a method cannot be parallelised, and why;
TornadoInsight then reports that, and offers no kernel.

With TornadoVM and a JDK 21+ project JDK, you can tick **Run each kernel on this machine** in the
dialog: each kernel that passes the checks is then compiled and run with TornadoVM, and compared
with the original method, which also runs, on two synthetic data sets: arrays of 4096 values from
0.5 to 1.5, then of 4097 (an odd length, which no work-group size divides) values from -1 to 1 with
zeros. Integers and 2D or 3D data follow the method's shape. The kernel must run on the device: one
TornadoVM runs in Java instead (a bailout) does not pass. A kernel that fails or gives different
results goes back to the model; if the last answer still fails or gives different results, no
kernel is offered and the failure or difference is reported. This runs code the model wrote, with your user's rights:
a kernel may use only the device side of the TornadoVM API (its types, `TornadoMath`, `KernelContext`
and `TileContext`), `Math`, the primitive wrappers and your project's code, and no strings. The
project methods it calls and the fields it uses are copied with it and held to the same rules, and
its grid may use only its parameters and arithmetic. The model's code runs without your
`ANTHROPIC_API_KEY` in its environment. Running is off by default; **Fastest (measured)**
turns it on, since it times the kernels. TornadoVM is set up and the project JDK is checked against it first,
as for dynamic inspection; if they do not fit, the kernels are shown as not run, and why.

A diff then shows the result. You choose whether **Accept** adds the kernel beside the method, as
`<name>Kernel`, leaving the method and its callers as they are, or replaces the method with it,
keeping its name, access modifier and doc comment; Undo restores the original. A Kernel API or Tile
API kernel does one thread's part of the work and must be launched from a TaskGraph, so the preview
warns that the method's calls stop working if it replaces the method. Replacing is the default for
every API. If a replacing kernel changes the signature, the preview says how many calls must be
updated.

When the kernel replaces the method, TornadoInsight also rewrites the calls to it in the same file so
that they launch the kernel with TornadoVM, and shows them in the diff; untick **Also rewrite the
calls** to leave them as they are. The first call builds a `TaskGraph` and a `TornadoExecutionPlan`
in a try-with-resources block and executes it; the later calls with the same arguments only replay
the plan with `executionPlan.execute()`, and a call in a loop whose arguments do not change gets its
plan built before the loop. The TaskGraph transfers the arrays the kernel reads to the device once
(`FIRST_EXECUTION`), or at every execution if the code changes them between executions, and the
arrays it writes back to the host after every execution. Kernel API and Tile API kernels are
launched on their grid with a `GridScheduler`. This is done by the plugin, not the model: only the
calls change, and the statements the TaskGraph and the plan need are added around them. A call whose
value is used, one in a kernel or outside a method, or one with an array argument that is not a
variable is left as it is, and the preview says why; calls in other files are not changed.

The transformation runs in the background and can be cancelled; you can keep editing
meanwhile, and the preview warns if the method itself was changed. Transformations run one at a
time, in the order they were started, since a local server may answer one request at a time and
timings need the GPU to themselves: the others wait in the status bar.

## Getting started

### Requirements
- IntelliJ IDEA 2023.1 or newer (or another JetBrains IDE with Java support)
- No TornadoVM installation: dynamic inspection and running transformed kernels use
  [TornadoVM](https://github.com/beehive-lab/TornadoVM) 8.2.0 from Maven Central, which TornadoInsight
  downloads the first time it needs it (see [TornadoVM](#tornadovm))
- A device TornadoVM can use: on macOS, OpenCL and Metal come with the system; on Linux and Windows,
  install the OpenCL or CUDA (NVIDIA) driver of your GPU. The Tile API needs an NVIDIA GPU (the CUDA
  backend)
- For AI-assisted transformation, a local server with the OpenAI chat API, or a Claude API key
- A JDK 21 or newer as the project JDK. With a TornadoVM SDK instead of Maven Central, the JDK
  that SDK requires, and a standard OpenJDK build, not a GraalVM one

### Install
In *Settings | Plugins | Marketplace*, search for **TornadoInsight**, install it and restart the IDE.
The plugin's page is [plugins.jetbrains.com/plugin/23309-tornadoinsight](https://plugins.jetbrains.com/plugin/23309-tornadoinsight).

### TornadoVM
TornadoInsight needs no TornadoVM installation. The first time dynamic inspection or Tornadify runs a
kernel, it downloads TornadoVM 8.2.0 from Maven Central (`io.github.beehive-lab:tornado-runtime`,
`tornado-matrices` and the drivers), in the build for the project JDK: `8.2.0-jdk21` for JDK 21,
`8.2.0-jdk22plus` for JDK 22 and newer. The drivers call OpenCL, CUDA and Metal through
`java.lang.foreign`, so these jars are all of TornadoVM. They go to your local Maven repository
(`~/.m2/repository`) and are reused from there; they are fetched from the repositories in
*Settings | Build, Execution, Deployment | Remote Jar Repositories*, so a mirror set there is used too.
TornadoInsight then finds out which backends start on your machine (OpenCL and Metal on macOS, CUDA
and OpenCL on Linux and Windows) and runs the kernels with the project JDK's `java`. The
TornadoInsight Console says which TornadoVM ran them, and *Settings | Other Settings | TornadoInsight*
which one will. TornadoVM keeps its settings in `~/.tornadovm`.

#### Use a TornadoVM SDK instead
To use an installed TornadoVM SDK instead, such as a local build, an older release or one with the
HIP backend, set the `TORNADOVM_HOME` environment variable to it; unset it to go back to Maven
Central. If it points at something that is not a TornadoVM SDK, TornadoInsight warns and uses Maven
Central instead. You can install an SDK with [SDKMAN!](https://sdkman.io) (`sdk install tornadovm`) or from
[tornadovm.org/downloads](https://www.tornadovm.org/downloads). The variable must be visible to the IDE
process. IDEs started from a launcher, the Dock or JetBrains Toolbox do not read shell files such as
`~/.bashrc`, so set it as follows (`which tornado` shows where your SDK is):

- **Linux (systemd):** create `~/.config/environment.d/tornado.conf` containing
  `TORNADOVM_HOME=/absolute/path/to/tornado-sdk`, then log out and back in.
- **macOS:** run `launchctl setenv TORNADOVM_HOME /absolute/path/to/tornado-sdk`, then quit the IDE
  (Cmd+Q) and start it again.
- **Windows:** add a user variable `TORNADOVM_HOME=C:\path\to\tornado-sdk` under
  *System Properties | Environment Variables*, then restart the IDE.

### Configure
*Settings | Other Settings | TornadoInsight* has one setting, **Max array size**: the length of the
arrays (and the size of the other inputs) that dynamic inspection creates as test data. Dynamic
inspection uses the project JDK from *File | Project Structure*.

*Settings | Other Settings | TornadoInsight | AI-Assisted Transformation* sets up the model that
transforms Java methods into TornadoVM kernels. It is off until you enable it, because it sends code
to the model:
- **Local server**: any server with the OpenAI chat API, such as
  jitllm, llama.cpp, vLLM, Ollama or LM Studio. The default URL is jitllm's,
  `http://localhost:8090/v1`; the others serve by default at `http://localhost:8080/v1`
  (llama.cpp), `:8000/v1` (vLLM), `:11434/v1` (Ollama) and `:1234/v1` (LM Studio). **Max answer
  tokens** (8192 by default) limits each answer: a kernel takes 1K to 3K tokens, so the limit
  mostly stops a model that rambles; raise it for a model that reasons before it answers. An
  answer cut off at the limit is reported, not sent back. The code stays on your machine or network; a plain `http://`
  URL to another machine is flagged, since the code and the key would cross the network unencrypted.
- **Claude API**: Anthropic's API, model `claude-opus-5-5` by default. The key is kept in the IDE
  password store; if none is set, `ANTHROPIC_API_KEY` is used. The code is sent to Anthropic.

Besides the code, the model is told the name and TornadoVM backend of the device the kernel will
run on and, when kernels are run, the compiler errors, mismatches and part of TornadoVM's output
for each failure, with your directories replaced by names such as `$TORNADOVM_HOME` and `~`.

**Test Connection** checks the server and the key, and lists the models a local server serves.

## Limitations
- **Dynamic inspection runs a copy of the kernel.** The generated test program contains a copy of
  the kernel, the helper methods it calls and the fields they use, from any class of the project.
  Kernels that use other project classes as types (as parameters, objects or enum constants), or
  that call libraries other than the JDK and TornadoVM, cannot be inspected dynamically.

## Developing TornadoInsight
Building the plugin, running it in a sandbox IDE, the code layout, the tests and the developer tools
are described in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Acknowledgments

This work is partially supported by the following EU & UKRI grants (most recent first):
- EU Horizon Europe & UKRI [P2CODE 101093069](https://p2code-project.eu/).
- EU Horizon Europe & UKRI [AERO 101092850](https://aero-project.eu/).
- EU Horizon Europe & UKRI [ENCRYPT 101070670](https://encrypt-project.eu).
- EU Horizon Europe & UKRI [TANGO 101070052](https://tango-project.eu).
- EU Horizon 2020 [ELEGANT 957286](https://www.elegant-h2020.eu/).

## License
[![License: Apache 2](https://img.shields.io/badge/License-Apache%202.0-red.svg)](LICENSE)
