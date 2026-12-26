package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputer
import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputers
import com.danielealbano.androidremotecontrolmcp.di.IoDispatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Backs the Approved computers screen: lists them and takes their access away. */
@HiltViewModel
class ApprovedComputersViewModel
    @Inject
    constructor(
        private val pairedComputers: PairedComputers,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        val computers: StateFlow<List<PairedComputer>> =
            pairedComputers
                .observe()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_TIMEOUT_MS), emptyList())

        fun remove(id: String) {
            viewModelScope.launch(ioDispatcher) { pairedComputers.remove(id) }
        }

        private companion object {
            const val FLOW_TIMEOUT_MS = 5_000L
        }
    }
