# Launcher's R8 rules. The libraries (Wear Compose, watchface-client) bring their own.

# :system calls Android 11's system and hidden API, compiled against the framework's headers (owner's D16, as Settings):
# classes that the public android.jar R8 sees doesn't have. They exist on the watch; none is implemented in this app
# (an implementation of a system-only interface would need keeping by name: Settings' WifiActionListener lesson).
-dontwarn android.net.wifi.WifiManager$ActionListener

# Stack traces stay readable enough to report
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Reproducible builds: R8 9.5 narrows the Continuation parameter of these two methods to
# ContinuationImpl in some runs and not in others (a race between its threads), and classes.dex
# changes with it. Kept as written, they come out the same every time.
-keep class kotlinx.coroutines.flow.FlowKt__LimitKt {
    *** *emitAbort*(...);
}
