# The embedded keyboard exposes ordinary Java/View APIs; only cdict's JNI looks classes up by name.
-keep class juloo.cdict.** { *; }
