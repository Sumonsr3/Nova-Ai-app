package com.novaai.app.ui.tasks

import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.ui.notes.NotesScreen

/** Archer-এর মতো Tasks আর Notes একই "TASKS & NOTES" পেজে। */
@Composable
fun TasksScreen(vm: AppViewModel, nav: NavController) = NotesScreen(vm, nav)
