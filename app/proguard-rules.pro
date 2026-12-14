# Launcher's R8 rules. The libraries (Wear Compose, watchface-client) bring their own.

# Stack traces stay readable enough to report
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Reproducible builds: R8 9.5 narrows the Continuation parameter of these two methods to
# ContinuationImpl in some runs and not in others (a race between its threads), and classes.dex
# changes with it. Kept as written, they come out the same every time.
-keep class kotlinx.coroutines.flow.FlowKt__LimitKt {
    *** *emitAbort*(...);
}
