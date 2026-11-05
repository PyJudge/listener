package com.listener.presentation.theme

import androidx.compose.ui.graphics.vector.ImageVector
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.AudioLines
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.CircleAlert
import com.composables.icons.lucide.CirclePlay
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Eye
import com.composables.icons.lucide.EyeOff
import com.composables.icons.lucide.FastForward
import com.composables.icons.lucide.FileAudio
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.GraduationCap
import com.composables.icons.lucide.GripVertical
import com.composables.icons.lucide.Hourglass
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.ListMusic
import com.composables.icons.lucide.ListPlus
import com.composables.icons.lucide.Menu
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Podcast
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.Repeat
import com.composables.icons.lucide.Rewind
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.SkipBack
import com.composables.icons.lucide.SkipForward
import com.composables.icons.lucide.Timer
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.Volume2
import com.composables.icons.lucide.X

/**
 * 앱 전체 아이콘 (Lucide, 1.5~2px 선 아이콘). Material 아이콘을 직접 쓰지 말고 여기를 거친다.
 */
object AppIcons {
    val Add: ImageVector get() = Lucide.Plus
    val ArrowBack: ImageVector get() = Lucide.ArrowLeft
    val AudioFile: ImageVector get() = Lucide.FileAudio
    val Check: ImageVector get() = Lucide.Check
    val Clear: ImageVector get() = Lucide.X
    val Close: ImageVector get() = Lucide.X
    val Delete: ImageVector get() = Lucide.Trash2
    val DragHandle: ImageVector get() = Lucide.GripVertical
    val Edit: ImageVector get() = Lucide.Pencil
    val Error: ImageVector get() = Lucide.CircleAlert
    val ErrorOutline: ImageVector get() = Lucide.CircleAlert
    val FastForward: ImageVector get() = Lucide.FastForward
    val FastRewind: ImageVector get() = Lucide.Rewind
    val Folder: ImageVector get() = Lucide.Folder
    val GraphicEq: ImageVector get() = Lucide.AudioLines
    val Home: ImageVector get() = Lucide.House
    val HourglassBottom: ImageVector get() = Lucide.Hourglass
    val KeyboardArrowDown: ImageVector get() = Lucide.ChevronDown
    val KeyboardArrowRight: ImageVector get() = Lucide.ChevronRight
    val Menu: ImageVector get() = Lucide.Menu
    val MoreVert: ImageVector get() = Lucide.EllipsisVertical
    val Pause: ImageVector get() = Lucide.Pause
    val PlayArrow: ImageVector get() = Lucide.Play
    val PlaylistAdd: ImageVector get() = Lucide.ListPlus
    val PlaylistPlay: ImageVector get() = Lucide.CirclePlay
    val Podcasts: ImageVector get() = Lucide.Podcast
    val Queue: ImageVector get() = Lucide.Layers
    val QueueMusic: ImageVector get() = Lucide.ListMusic
    val Refresh: ImageVector get() = Lucide.RefreshCw
    val Repeat: ImageVector get() = Lucide.Repeat
    val School: ImageVector get() = Lucide.GraduationCap
    val Search: ImageVector get() = Lucide.Search
    val Settings: ImageVector get() = Lucide.Settings
    val SkipNext: ImageVector get() = Lucide.SkipForward
    val SkipPrevious: ImageVector get() = Lucide.SkipBack
    val Speed: ImageVector get() = Lucide.Gauge
    val Timer: ImageVector get() = Lucide.Timer
    val Visibility: ImageVector get() = Lucide.Eye
    val VisibilityOff: ImageVector get() = Lucide.EyeOff
    val VolumeUp: ImageVector get() = Lucide.Volume2
}
