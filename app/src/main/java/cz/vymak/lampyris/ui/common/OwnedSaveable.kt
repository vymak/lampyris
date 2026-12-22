package cz.vymak.lampyris.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.autoSaver
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * [rememberSaveable] for the fields of a dialog that edits an object held only by the ViewModel. When the process dies,
 * the ViewModel and with it the open dialog are gone, but the saved fields wait for the next dialog shown at the same
 * place, which may edit another object. They are therefore saved with their [owner] (the object's id, null = a new one)
 * and restored for the same owner only. A rotation keeps the ViewModel, so it keeps the fields too.
 */
@Composable
internal fun <T> rememberSaveableOf(
    owner: String?,
    vararg inputs: Any?,
    stateSaver: Saver<T, out Any> = autoSaver(),
    init: () -> T,
): MutableState<T> =
    rememberSaveable(owner, *inputs, saver = ownedStateSaver(owner, stateSaver)) { mutableStateOf(init()) }

/** Saves a state as (owner, value); a value of another owner is not restored. */
internal fun <T> ownedStateSaver(owner: String?, valueSaver: Saver<T, out Any>): Saver<MutableState<T>, Any> {
    @Suppress("UNCHECKED_CAST")
    val inner = valueSaver as Saver<T, Any>
    return Saver(
        save = { state -> arrayListOf(owner, with(inner) { save(state.value) }) },
        restore = { saved ->
            val (savedOwner, value) = saved as List<*>
            @Suppress("UNCHECKED_CAST")
            if (savedOwner != owner) null else mutableStateOf(value?.let(inner::restore) as T)
        },
    )
}
