xml files: 6

### TEST-com.invoke.mobile.data.ServerProbeCertTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.ServerProfileTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.api.InvokeApiParsingTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.generation.GenerationGraphTest.xml
- MSG: com.invoke.mobile.data.generation.GenBuildException: T5 Encoder is required for this model family.
- MSG: com.invoke.mobile.data.generation.GenBuildException: T5 Encoder is required for this model family.
- MSG: java.lang.AssertionError
  AT: at com.invoke.mobile.data.generation.GenerationGraphTest.flux2 control is rejected on klein and flux native pid halves the noise size(GenerationGraphTest.kt:686)

### TEST-com.invoke.mobile.util.CertIssuesTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.util.UrlUtilsTest.xml
- (no failure elements)

### gradle_tests.log tail
```
/src/main/java/com/invoke/mobile/ui/screens/GalleryScreen.kt:224:51 'val Icons.Filled.Sort: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.Sort.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/ui/screens/HomeScreen.kt:90:56 'val Icons.Filled.ReceiptLong: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ReceiptLong.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/ui/screens/HomeScreen.kt:290:21 Condition is always 'false'.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/ui/screens/NativeDashboardScreen.kt:168:43 'val Icons.Filled.ReceiptLong: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.ReceiptLong.

> Task :app:compileDebugJavaWithJavac
> Task :app:bundleDebugClassesToRuntimeJar
> Task :app:processDebugJavaRes
> Task :app:bundleDebugClassesToCompileJar
> Task :app:compileDebugUnitTestKotlin
> Task :app:compileDebugUnitTestJavaWithJavac NO-SOURCE
> Task :app:processDebugUnitTestJavaRes

> Task :app:testDebugUnitTest

GenerationGraphTest > flux fit pid resizes back to the requested dimensions FAILED
    com.invoke.mobile.data.generation.GenBuildException: T5 Encoder is required for this model family.
        at app//com.invoke.mobile.data.generation.GraphContext.require(GraphBuilders.kt:40)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt.buildFluxGraph(GraphFamilies.kt:302)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt$familyGraphBuilder$3.invoke(GraphFamilies.kt:1353)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt$familyGraphBuilder$3.invoke(GraphFamilies.kt:1353)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt.compileGenerateGraph(GraphFamilies.kt:1375)
        at app//com.invoke.mobile.data.generation.GenerationGraphTest.flux fit pid resizes back to the requested dimensions(GenerationGraphTest.kt:707)

GenerationGraphTest > flux controlnet uses flux_controlnet and flux control lora uses the loader FAILED
    com.invoke.mobile.data.generation.GenBuildException: T5 Encoder is required for this model family.
        at app//com.invoke.mobile.data.generation.GraphContext.require(GraphBuilders.kt:40)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt.buildFluxGraph(GraphFamilies.kt:302)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt$familyGraphBuilder$3.invoke(GraphFamilies.kt:1353)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt$familyGraphBuilder$3.invoke(GraphFamilies.kt:1353)
        at app//com.invoke.mobile.data.generation.GraphFamiliesKt.compileGenerateGraph(GraphFamilies.kt:1375)
        at app//com.invoke.mobile.data.generation.GenerationGraphTest.flux controlnet uses flux_controlnet and flux control lora uses the loader(GenerationGraphTest.kt:618)

GenerationGraphTest > flux2 control is rejected on klein and flux native pid halves the noise size FAILED
    java.lang.AssertionError
        at org.junit.Assert.fail(Assert.java:87)
        at org.junit.Assert.assertTrue(Assert.java:42)
        at org.junit.Assert.assertTrue(Assert.java:53)
        at com.invoke.mobile.data.generation.GenerationGraphTest.flux2 control is rejected on klein and flux native pid halves the noise size(GenerationGraphTest.kt:686)

89 tests completed, 3 failed

> Task :app:testDebugUnitTest FAILED
gradle/actions: Writing build results to /home/runner/work/_temp/.gradle-actions/build-results/__run_2-1798749475806.json

FAILURE: Build failed with an exception.

* What went wrong:
Execution failed for task ':app:testDebugUnitTest'.
> There were failing tests. See the report at: file:///home/runner/work/invoke_mobile/invoke_mobile/app/build/reports/tests/testDebugUnitTest/index.html

* Try:
> Run with --scan to get full insights.

BUILD FAILED in 34s
26 actionable tasks: 26 executed

```