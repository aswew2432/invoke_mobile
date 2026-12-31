xml files: 6

### TEST-com.invoke.mobile.data.ServerProbeCertTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.ServerProfileTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.api.InvokeApiParsingTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.data.generation.GenerationGraphTest.xml
- MSG: java.lang.AssertionError: expected:<256> but was:<1024>
  AT: at com.invoke.mobile.data.generation.GenerationGraphTest.flux2 control is rejected on klein and flux native pid halves the noise size(GenerationGraphTest.kt:700)

### TEST-com.invoke.mobile.util.CertIssuesTest.xml
- (no failure elements)

### TEST-com.invoke.mobile.util.UrlUtilsTest.xml
- (no failure elements)

### gradle_tests.log tail
```
d. Deprecated in Java.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/data/SecureStore.kt:41:40 'enum class PrefKeyEncryptionScheme : Enum<EncryptedSharedPreferences.PrefKeyEncryptionScheme!>' is deprecated. Deprecated in Java.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/data/SecureStore.kt:42:13 'class EncryptedSharedPreferences : Any, SharedPreferences' is deprecated. Deprecated in Java.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/data/SecureStore.kt:42:40 'enum class PrefValueEncryptionScheme : Enum<EncryptedSharedPreferences.PrefValueEncryptionScheme!>' is deprecated. Deprecated in Java.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/data/api/InvokeApi.kt:420:59 Java type mismatch: inferred type is 'Nothing?', but 'String' was expected.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/data/generation/ModelFamily.kt:47:20 Condition is always 'false'.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/ui/components/InvokeWebView.kt:66:22 'var databaseEnabled: Boolean' is deprecated. Deprecated in Java.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/ui/i18n/LocaleHelper.kt:14:31 'constructor(p0: String!): Locale' is deprecated. Deprecated in Java.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/ui/i18n/LocaleHelper.kt:28:31 'constructor(p0: String!): Locale' is deprecated. Deprecated in Java.
w: file:///home/runner/work/invoke_mobile/invoke_mobile/app/src/main/java/com/invoke/mobile/ui/screens/GalleryScreen.kt:224:51 'val Icons.Filled.Sort: ImageVector' is deprecated. Use the AutoMirrored version at Icons.AutoMirrored.Filled.Sort.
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

> Task :app:testDebugUnitTest FAILED

GenerationGraphTest > flux2 control is rejected on klein and flux native pid halves the noise size FAILED
    java.lang.AssertionError: expected:<256> but was:<1024>
        at org.junit.Assert.fail(Assert.java:89)
        at org.junit.Assert.failNotEquals(Assert.java:835)
        at org.junit.Assert.assertEquals(Assert.java:120)
        at org.junit.Assert.assertEquals(Assert.java:146)
        at com.invoke.mobile.data.generation.GenerationGraphTest.flux2 control is rejected on klein and flux native pid halves the noise size(GenerationGraphTest.kt:700)

89 tests completed, 1 failed
gradle/actions: Writing build results to /home/runner/work/_temp/.gradle-actions/build-results/__run_2-1798749723320.json

FAILURE: Build failed with an exception.

* What went wrong:
Execution failed for task ':app:testDebugUnitTest'.
> There were failing tests. See the report at: file:///home/runner/work/invoke_mobile/invoke_mobile/app/build/reports/tests/testDebugUnitTest/index.html

* Try:
> Run with --scan to get full insights.

BUILD FAILED in 40s
26 actionable tasks: 26 executed

```