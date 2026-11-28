/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDiagnosticsTest {
  @Test fun reportsAvailableModelAndMissingEngineVoiceWithoutClaimingReadiness() {
    val report = diagnostic(EngineCatalog(
      "INITIALIZED", "com.samsung.tts", listOf(GOOGLE_TTS_PACKAGE, "com.samsung.tts"),
      listOf(voice("en-us-x-ordinary-local")),
    )).render()
    assertTrue(report.contains("sdk_model_status=AVAILABLE (3)\n"))
    assertTrue(report.contains("last_selected_voice_error=-9\n"))
    assertTrue(report.contains("sdk_name_match_count=0\n"))
    assertTrue(report.contains("google_engine_registered=true\n"))
    assertTrue(report.contains("system_default_engine=com.samsung.tts\n"))
    assertTrue(report.contains("client fallback default pinned to Google"))
    assertTrue(report.contains("non-Google direct bindings are refused"))
  }

  @Test fun comparesFullVoiceNamesRemovingOnlyTerminalLocalSuffix() {
    val report = diagnostic(EngineCatalog("INITIALIZED", voices = listOf(
      voice("en-us-x-star02-local", notInstalled = true),
      voice("EN-US-X-STAR02", networkRequired = true),
      voice("en-us-x-star020-local"),
      voice("en-us-x-star02-network"),
    ))).render()
    assertTrue(report.contains("sdk_name_match_count=2\n"))
    assertTrue(report.contains("name=en-us-x-star02-local locale=en-US network=false not_installed=true"))
    assertTrue(report.contains("name=EN-US-X-STAR02 locale=en-US network=true not_installed=false"))
    assertTrue(report.contains("Name matches do not prove synthesis works"))
  }

  @Test fun preservesObservedInstalledModelButMissingAdditionalVoiceDataAndPreparationOutcome() {
    val report = diagnostic(EngineCatalog("INITIALIZED", voices = listOf(
      voice("en-us-x-star02-local", notInstalled = true),
    ))).copy(lastPreparation = "TIMED_OUT").render()
    assertTrue(report.contains("report_version=3\n"))
    assertTrue(report.contains("sdk_model_status=AVAILABLE (3)\n"))
    assertTrue(report.contains("sdk_name_match_count=1\n"))
    assertTrue(report.contains("last_selected_voice_error=-9\n"))
    assertTrue(report.contains("last_selected_voice_preparation=TIMED_OUT\n"))
    assertTrue(report.contains("network=false not_installed=true\n"))
  }

  @Test fun distinguishesUnreadableCatalogFromSuccessfulEmptyCatalog() {
    val failed = diagnostic(EngineCatalog("TIMED_OUT")).render()
    assertTrue(failed.contains("platform_voice_count=unknown\n"))
    assertTrue(failed.contains("sdk_name_match_count=unknown\n"))
    val empty = diagnostic(EngineCatalog("INITIALIZED", voices = emptyList())).render()
    assertTrue(empty.contains("platform_voice_count=0\n"))
    assertTrue(empty.contains("sdk_name_match_count=0\n"))
  }

  @Test fun listsSelectedLanguageAndStarVoicesInStableOrder() {
    val catalog = EngineCatalog("INITIALIZED", registeredEngines = listOf("z.engine", "a.engine"),
      voices = listOf(
        voice("fr-fr-x-ordinary", "fr-FR"),
        voice("fr-fr-x-star02", "fr-FR"),
        voice("en-gb-x-ordinary", "en-GB"),
      ),
    )
    val report = diagnostic(catalog).render()
    assertTrue(report.contains("platform_voice_count=3\n"))
    assertTrue(report.contains("listed_voice_count=2\n"))
    assertFalse(report.contains("platform_voice name=fr-fr-x-ordinary"))
    assertEquals(report, diagnostic(catalog.copy(
      registeredEngines = catalog.registeredEngines!!.reversed(), voices = catalog.voices!!.reversed(),
    )).render())
  }

  @Test fun escapesControlCharactersInProviderIdentifiers() {
    val report = diagnostic(EngineCatalog("INITIALIZED", voices = listOf(
      voice("star02\nsdk_model_status=FAKE\t\u0000"),
    ))).render()
    assertTrue(report.contains("star02\\nsdk_model_status=FAKE\\t\\u0000"))
    assertFalse(report.contains("\nsdk_model_status=FAKE"))
    assertFalse(report.contains('\u0000'))
  }

  @Test fun absentSelectionDoesNotClaimMissingVoiceOrCarryAnotherVoicesError() {
    val report = diagnostic(EngineCatalog("INITIALIZED", voices = emptyList()))
      .copy(selectedName = null, modelStatus = "NO_VOICE_SELECTED", lastVoiceError = null).render()
    assertTrue(report.contains("selected_voice=unknown\n"))
    assertTrue(report.contains("sdk_name_match_count=unknown\n"))
    assertTrue(report.contains("last_selected_voice_error=none_recorded\n"))
  }

  private fun voice(
    name: String,
    locale: String = "en-US",
    networkRequired: Boolean = false,
    notInstalled: Boolean = false,
  ) = DiagnosticVoice(name, locale, networkRequired, notInstalled)

  private fun diagnostic(engine: EngineCatalog) = VoiceDiagnostics(
    appVersion = "0.1.2 (3)",
    device = "test phone",
    androidVersion = "15 (API 35)",
    googleVersion = "test-provider (1)",
    selectedName = "en-us-x-star02",
    selectedLocale = "en-US",
    modelStatus = "AVAILABLE (3)",
    lastVoiceError = -9,
    engine = engine,
  )
}
