package com.omrscanner.app.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.omrscanner.app.ui.docs.DocEditorScreen
import com.omrscanner.app.ui.docs.DocsScreen
import com.omrscanner.app.ui.docs.LocalPageArt
import com.omrscanner.app.ui.docs.PageEditorScreen
import com.omrscanner.app.ui.docs.TrimScreen
import com.omrscanner.app.ui.exams.AnalysisScreen
import com.omrscanner.app.ui.exams.ResultSheetScreen
import com.omrscanner.app.ui.exams.AnswerKeyScreen
import com.omrscanner.app.ui.exams.BankScreen
import com.omrscanner.app.ui.exams.ExamScreen
import com.omrscanner.app.ui.exams.ExamSettingsScreen
import com.omrscanner.app.ui.exams.ExamsScreen
import com.omrscanner.app.ui.exams.LecturerPapersScreen
import com.omrscanner.app.ui.exams.MakeExamScreen
import com.omrscanner.app.ui.exams.NewExamScreen
import com.omrscanner.app.ui.exams.PrintScreen
import com.omrscanner.app.ui.exams.PythagorasScreen
import com.omrscanner.app.ui.exams.ReviewScreen
import com.omrscanner.app.ui.exams.StudentsScreen
import com.omrscanner.app.ui.scan.OmrScanScreen
import com.omrscanner.app.ui.settings.SettingsScreen
import com.omrscanner.app.ui.theme.PageBg

/**
 * Where everything is. There are no tabs: Home lists the exams (and the document scanner, a separate tool),
 * New exam asks where the exam comes from, each exam is its steps in the order they're done (print the
 * sheets, answer key, scan, and for an exam from a website, send the results back) with its results under
 * them, and Settings sits behind the gear on Home.
 */
object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    /** Settings with the Lecturer.bd sign-in open; signing in comes back here. */
    const val SIGN_IN = "settings?signin=true"
    const val NEW_EXAM = "exam/new"
    /** An exam made on the phone: its name, its questions and students, and the sheet they make. */
    const val MAKE_EXAM = "make-exam"
    const val LECTURER_PAPERS = "lecturer/papers"
    const val PYTHAGORAS = "pythagoras"
    const val DOCS = "docs"
    /** A Pythagoras exam's answers brought into an exam already on the phone. */
    fun pythagorasInto(id: Long) = "pythagoras?into=$id"
    fun exam(id: Long) = "exam/$id"
    fun key(id: Long) = "exam/$id/key"
    fun bank(id: Long) = "exam/$id/key/bank"
    fun print(id: Long) = "exam/$id/print"
    fun scan(id: Long) = "exam/$id/scan"
    /** The scanner for one sheet again: its next read replaces [sheet]'s. */
    fun rescan(id: Long, sheet: Long) = "exam/$id/scan?replace=$sheet"
    /** The scanner for a sheet filled in with the right answers: it's read as the answer key. */
    fun scanKey(id: Long) = "exam/$id/scan?key=true"
    fun review(id: Long, sheet: Long) = "exam/$id/review/$sheet"
    fun examSettings(id: Long) = "exam/$id/settings"
    fun students(id: Long) = "exam/$id/students"
    fun analysis(id: Long) = "exam/$id/analysis"
    /** Everyone's marks and positions, as a PDF to share or print. */
    fun results(id: Long) = "exam/$id/results"
    fun doc(id: Long) = "doc/$id"
    fun page(doc: Long, page: Long) = "doc/$doc/page/$page"
    fun trim(doc: Long, page: Long) = "doc/$doc/page/$page/trim"
}

@Composable
fun AppRoot() {
    val nav = rememberNavController()
    val vm: AppViewModel = viewModel()
    Box(Modifier.fillMaxSize().background(PageBg)) {
        CompositionLocalProvider(LocalPageArt provides vm.art) { AppNav(vm, nav) }
    }
}

@Composable
private fun AppNav(vm: AppViewModel, nav: NavHostController) {
    NavHost(
        nav, startDestination = Routes.HOME,
        enterTransition = { fadeIn(tween(180)) }, exitTransition = { fadeOut(tween(120)) },
        popEnterTransition = { fadeIn(tween(180)) }, popExitTransition = { fadeOut(tween(120)) },
    ) {
        composable(Routes.HOME) { ExamsScreen(vm, nav) }
        composable("settings?signin={signin}", listOf(navArgument("signin") { type = NavType.BoolType; defaultValue = false })) {
            SettingsScreen(vm, nav, it.arguments!!.getBoolean("signin"))
        }
        composable(Routes.NEW_EXAM) { NewExamScreen(vm, nav) }
        composable(Routes.MAKE_EXAM) { MakeExamScreen(vm, nav) }
        composable(Routes.LECTURER_PAPERS) { LecturerPapersScreen(vm, nav) }
        composable("pythagoras?into={into}", listOf(navArgument("into") { type = NavType.LongType; defaultValue = -1L })) {
            PythagorasScreen(vm, nav, it.arguments!!.getLong("into").takeIf { id -> id >= 0 })
        }
        exam("") { ExamScreen(vm, nav, it) }
        // the key scanner hands back the set it filled, to show
        composable("exam/{id}/key", listOf(navArgument("id") { type = NavType.LongType })) {
            AnswerKeyScreen(vm, nav, it.arguments!!.getLong("id"), it.savedStateHandle)
        }
        exam("/key/bank") { BankScreen(vm, nav, it) }
        exam("/print") { PrintScreen(vm, nav, it) }
        composable(
            "exam/{id}/scan?replace={replace}&key={key}",
            listOf(
                navArgument("id") { type = NavType.LongType },
                navArgument("replace") { type = NavType.LongType; defaultValue = -1L },
                navArgument("key") { type = NavType.BoolType; defaultValue = false },
            ),
        ) {
            val args = it.arguments!!
            OmrScanScreen(vm, nav, args.getLong("id"), args.getLong("replace").takeIf { r -> r >= 0 }, key = args.getBoolean("key"))
        }
        exam("/settings") { ExamSettingsScreen(vm, nav, it) }
        exam("/students") { StudentsScreen(vm, nav, it) }
        exam("/analysis") { AnalysisScreen(vm, nav, it) }
        exam("/results") { ResultSheetScreen(vm, nav, it) }
        composable(
            "exam/{id}/review/{sheet}",
            listOf(navArgument("id") { type = NavType.LongType }, navArgument("sheet") { type = NavType.LongType }),
        ) { ReviewScreen(vm, nav, it.arguments!!.getLong("id"), it.arguments!!.getLong("sheet")) }
        composable(Routes.DOCS) { DocsScreen(vm, nav) }
        composable("doc/{id}", listOf(navArgument("id") { type = NavType.LongType })) { DocEditorScreen(vm, nav, it.arguments!!.getLong("id")) }
        composable(
            "doc/{id}/page/{page}",
            listOf(navArgument("id") { type = NavType.LongType }, navArgument("page") { type = NavType.LongType }),
        ) { PageEditorScreen(vm, nav, it.arguments!!.getLong("id"), it.arguments!!.getLong("page")) }
        composable(
            "doc/{id}/page/{page}/trim",
            listOf(navArgument("id") { type = NavType.LongType }, navArgument("page") { type = NavType.LongType }),
        ) { TrimScreen(vm, nav, it.arguments!!.getLong("id"), it.arguments!!.getLong("page")) }
    }
}

/** A screen of one exam, at exam/{id}[path]. */
private fun NavGraphBuilder.exam(path: String, content: @Composable (Long) -> Unit) =
    composable("exam/{id}$path", listOf(navArgument("id") { type = NavType.LongType })) { content(it.arguments!!.getLong("id")) }
