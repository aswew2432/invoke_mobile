xml files: 6

### TEST-com.invoke.mobile.data.ServerProbeCertTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.ServerProfileTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.api.InvokeApiParsingTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.generation.GenerationGraphTest.xml
- MSG: java.lang.AssertionError
- MSG: java.lang.AssertionError
- MSG: java.util.NoSuchElementException: Collection contains no element matching the predicate.
- MSG: java.lang.AssertionError
- MSG: java.lang.AssertionError
- MSG: java.lang.AssertionError: expected:<3> but was:<1>
- MSG: java.lang.NullPointerException
- MSG: java.lang.AssertionError
- MSG: java.util.NoSuchElementException: List is empty.
- MSG: org.junit.ComparisonFailure: expected:<[euler]> but was:<[lcm]>
- MSG: java.lang.AssertionError
- MSG: java.lang.AssertionError
- MSG: org.junit.ComparisonFailure: expected:<vae-[key-]sd-1> but was:<vae-[]sd-1>
- MSG: java.lang.AssertionError

### TEST-com.invoke.mobile.util.CertIssuesTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.util.UrlUtilsTest.xml
- (no failure elements)

### gradle_tests.log tail
```
tive seeds with prompts like buildGeneratePromptBatchPlan(GenerationGraphTest.kt:590)

GenerationGraphTest > held seed keeps one seed and runs the batch count FAILED
    java.lang.NullPointerException
        at com.invoke.mobile.data.generation.GenerationGraphTest.held seed keeps one seed and runs the batch count(GenerationGraphTest.kt:616)

GenerationGraphTest > external openai graph matches buildExternalGraph with capability gating FAILED
    java.lang.AssertionError
        at org.junit.Assert.fail(Assert.java:87)
        at org.junit.Assert.assertTrue(Assert.java:42)
        at org.junit.Assert.assertTrue(Assert.java:53)
        at com.invoke.mobile.data.generation.GenerationGraphTest.external openai graph matches buildExternalGraph with capability gating(GenerationGraphTest.kt:564)

GenerationGraphTest > flux2 klein graph matches buildFlux2Pipeline and names missing components FAILED
    java.util.NoSuchElementException: List is empty.
        at kotlin.collections.CollectionsKt___CollectionsKt.single(_Collections.kt:616)
        at com.invoke.mobile.data.generation.GenerationGraphTest.flux2 klein graph matches buildFlux2Pipeline and names missing components(GenerationGraphTest.kt:300)

GenerationGraphTest > flow scheduler sets coerce to euler like coerceSchedulerForGraph FAILED
    org.junit.ComparisonFailure: expected:<[euler]> but was:<[lcm]>
        at org.junit.Assert.assertEquals(Assert.java:117)
        at org.junit.Assert.assertEquals(Assert.java:146)
        at com.invoke.mobile.data.generation.GenerationGraphTest.flow scheduler sets coerce to euler like coerceSchedulerForGraph(GenerationGraphTest.kt:663)

GenerationGraphTest > sd-1 graph matches the frontend buildSdPipeline non-sdxl branch FAILED
    java.lang.AssertionError
        at org.junit.Assert.fail(Assert.java:87)
        at org.junit.Assert.assertTrue(Assert.java:42)
        at org.junit.Assert.assertTrue(Assert.java:53)
        at com.invoke.mobile.data.generation.GenerationGraphTest.sd-1 graph matches the frontend buildSdPipeline non-sdxl branch(GenerationGraphTest.kt:117)

GenerationGraphTest > flux3 graph matches buildFlux3Graph with layout prompt and fixed euler scheduler FAILED
    java.lang.AssertionError
        at org.junit.Assert.fail(Assert.java:87)
        at org.junit.Assert.assertTrue(Assert.java:42)
        at org.junit.Assert.assertTrue(Assert.java:53)
        at com.invoke.mobile.data.generation.GenerationGraphTest.flux3 graph matches buildFlux3Graph with layout prompt and fixed euler scheduler(GenerationGraphTest.kt:487)

GenerationGraphTest > sd-1 with a vae override routes decode through vae_loader FAILED
    org.junit.ComparisonFailure: expected:<vae-[key-]sd-1> but was:<vae-[]sd-1>
        at org.junit.Assert.assertEquals(Assert.java:117)
        at org.junit.Assert.assertEquals(Assert.java:146)
        at com.invoke.mobile.data.generation.GenerationGraphTest.sd-1 with a vae override routes decode through vae_loader(GenerationGraphTest.kt:175)

GenerationGraphTest > ideogram-4 graph matches buildIdeogram4Graph with caption builder FAILED
    java.lang.AssertionError
        at org.junit.Assert.fail(Assert.java:87)
        at org.junit.Assert.assertTrue(Assert.java:42)
        at org.junit.Assert.assertTrue(Assert.java:53)
        at com.invoke.mobile.data.generation.GenerationGraphTest.ideogram-4 graph matches buildIdeogram4Graph with caption builder(GenerationGraphTest.kt:506)

82 tests completed, 14 failed

> Task :app:testDebugUnitTest FAILED
gradle/actions: Writing build results to /home/runner/work/_temp/.gradle-actions/build-results/__run_2-1798747582241.json

FAILURE: Build failed with an exception.

* What went wrong:
Execution failed for task ':app:testDebugUnitTest'.
> There were failing tests. See the report at: file:///home/runner/work/invoke_mobile/invoke_mobile/app/build/reports/tests/testDebugUnitTest/index.html

* Try:
> Run with --scan to get full insights.

BUILD FAILED in 1m 4s
26 actionable tasks: 26 executed

```