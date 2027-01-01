#!/bin/sh
# Runs the Kotlin tests that need neither Android, JNI nor Maven jars. Needs: kotlinc 2.1.0 and junit4 (apt).
# usage: KOTLINC_HOME=/path/to/kotlinc tools/kotlin-pure-tests.sh
cd "$(dirname "$0")/../app/src" || exit 2
K="${KOTLINC_HOME:?set KOTLINC_HOME}"
CP=test/resources:/usr/share/java/junit4.jar:/usr/share/java/hamcrest-core.jar:$K/lib/kotlinx-coroutines-core-jvm.jar
M=main/kotlin/com/blutheist/music
T=test/kotlin/com/blutheist/music
fail=0
run() {
  cls=$1; shift; out=$(mktemp -d)
  if "$K/bin/kotlinc" "$@" -cp "$CP" -d "$out" >"$out/log" 2>&1 &&
     java -cp "$out:$CP:$K/lib/kotlin-stdlib.jar" org.junit.runner.JUnitCore "com.blutheist.music.$cls" >"$out/run" 2>&1
  then echo "PASS $cls $(grep '^OK' "$out/run")"; else echo "FAIL $cls"; grep -h -m5 -E "error:|^[0-9]\)|expected" "$out/log" "$out/run" 2>/dev/null; fail=1; fi
}
run util.FormatTest $M/util/Format.kt $T/util/FormatTest.kt
run audio.EqMathTest $M/audio/EqMath.kt $T/audio/EqMathTest.kt
run backend.StreamPickTest $M/backend/StreamPick.kt $T/backend/StreamPickTest.kt
run backend.YtmAuthTest $M/backend/YtmAuth.kt $T/backend/YtmAuthTest.kt
run backend.YouTubeListLinkTest $M/backend/YouTubeListLink.kt $T/backend/YouTubeListLinkTest.kt
run backend.BackendHelpersTest $M/backend/LocalPaths.kt $M/backend/AudioTypes.kt $M/backend/HanFold.kt $T/backend/BackendHelpersTest.kt
run data.SyncRestoreTest $M/util/Quiet.kt $M/data/SyncRestore.kt $T/data/SyncRestoreTest.kt
run covers.CoversTest $M/covers/CoverDrum.kt $M/covers/CoverDrumData.kt $M/covers/PlaylistCovers.kt $T/covers/CoversTest.kt
run audio.LockArtTest $M/audio/LockArt.kt $T/audio/LockArtTest.kt
run lyrics.LyricsTextTest $M/backend/JsSpace.kt $M/lyrics/LyricsText.kt $T/lyrics/LyricsTextTest.kt
run lyrics.LyricsViewMathTest $M/lyrics/LyricsViewMath.kt $T/lyrics/LyricsViewMathTest.kt
run audio.EqScaleTest $M/audio/EqScale.kt $T/audio/EqScaleTest.kt
run audio.EqBoardTest $M/audio/EqMath.kt $M/audio/EqScale.kt $M/audio/EqBoard.kt $T/audio/EqBoardTest.kt
run util.AvatarChoicesTest $M/backend/JsSpace.kt $M/util/AvatarChoices.kt $T/util/AvatarChoicesTest.kt
run util.LibrarySmallTest $M/backend/JsSpace.kt $M/util/LibraryOrder.kt $M/util/AvatarLetter.kt $T/util/LibrarySmallTest.kt
run backend.DownloadedSourceTest $M/backend/AudioTypes.kt $M/backend/DownloadedSource.kt $T/backend/DownloadedSourceTest.kt
run playback.SpotifyWatchTest $M/playback/SpotifyWatch.kt $T/playback/SpotifyWatchTest.kt
run backend.FolderBrowseTest $M/backend/FolderBrowse.kt $T/backend/FolderBrowseTest.kt
run ui.icons.LucideDataTest $M/ui/icons/LucideData.kt $T/ui/icons/LucideDataTest.kt
run ui.CssMathTest $M/ui/CssMath.kt $T/ui/CssMathTest.kt
run ui.MenuRowsTest $M/ui/MenuRows.kt $T/ui/MenuRowsTest.kt
run ui.IntroMathTest $M/ui/IntroMath.kt $T/ui/IntroMathTest.kt
run ui.ShelfMathTest $M/ui/ShelfMath.kt $T/ui/ShelfMathTest.kt
run ui.HomeMathTest $M/ui/HomeMath.kt $T/ui/HomeMathTest.kt
run ui.CrateMathTest $M/ui/CrateMath.kt $T/ui/CrateMathTest.kt
run ui.SnapMathTest $M/ui/SnapMath.kt $T/ui/SnapMathTest.kt
run ui.WallMathTest $M/ui/WallMath.kt $M/ui/CoverDrum.kt $T/ui/WallMathTest.kt
run ui.shell.TabMemoryTest $M/ui/shell/TabMemory.kt $M/ui/shell/BackOrder.kt $T/ui/shell/TabMemoryTest.kt
run ui.BarMathTest $M/ui/BarMath.kt $T/ui/BarMathTest.kt
run ui.MorphMathTest $M/ui/MorphMath.kt $T/ui/MorphMathTest.kt
run ui.TourMathTest $M/ui/TourMath.kt $T/ui/TourMathTest.kt
run ui.MiniMathTest $M/ui/MiniMath.kt $T/ui/MiniMathTest.kt
run ui.PlayerMathTest $M/ui/player/PlayerMath.kt $T/ui/PlayerMathTest.kt
run ui.DrawerMathTest $M/ui/DrawerMath.kt $T/ui/DrawerMathTest.kt
run ui.OnboardingTextTest $M/ui/OnboardingText.kt $T/ui/OnboardingTextTest.kt
run ui.StackMathTest $M/ui/StackMath.kt $T/ui/StackMathTest.kt
run ui.shell.SearchSuggestTest $M/backend/JsSpace.kt $M/ui/shell/SearchSuggest.kt $T/ui/shell/SearchSuggestTest.kt
run ui.shell.StringSimTest $M/ui/shell/StringSim.kt $T/ui/shell/StringSimTest.kt
run ui.shell.QueueDragMathTest $M/ui/shell/QueueDragMath.kt $T/ui/shell/QueueDragMathTest.kt
run ui.search.SearchSectionsTest $M/ui/search/SearchSections.kt $T/ui/search/SearchSectionsTest.kt
run ui.search.RecentColumnsTest $M/ui/search/RecentColumns.kt $T/ui/search/RecentColumnsTest.kt
run ui.library.LocalListingTest $M/ui/library/LocalListing.kt $T/ui/library/LocalListingTest.kt
run ui.settings.SettingsModelTest $M/ui/settings/SettingsModel.kt $T/ui/settings/SettingsModelTest.kt
run replay.SameNameTest $M/replay/SameName.kt $T/replay/SameNameTest.kt
run replay.MeterTintTest $M/replay/MeterTint.kt $T/replay/MeterTintTest.kt
run replay.HourCurveTest $M/replay/HourCurve.kt $T/replay/HourCurveTest.kt
run replay.CoverWashTest $M/replay/CoverWash.kt $T/replay/CoverWashTest.kt
run replay.PeriodLabelTest $M/replay/PeriodLabel.kt $T/replay/PeriodLabelTest.kt
exit $fail
