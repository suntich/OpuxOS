package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                CodeWorkspaceApp()
            }
        }
    }
}

data class ProjectFile(
    val name: String,
    val path: String,
    val type: String,
    val codeContent: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeWorkspaceApp() {
    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf("Overview", "Files", "GitHub Guide", "Settings")

    var selectedFile by remember { mutableStateOf<ProjectFile?>(null) }

    val sampleFiles = remember {
        listOf(
            ProjectFile(
                name = "MainActivity.kt",
                path = "app/src/main/java/com/example/MainActivity.kt",
                type = "Kotlin",
                codeContent = "package com.example\n\nimport android.os.Bundle\nimport androidx.activity.ComponentActivity\n\nclass MainActivity : ComponentActivity() {\n    // Ready for your GitHub project source code!\n}"
            ),
            ProjectFile(
                name = "build.gradle.kts",
                path = "app/build.gradle.kts",
                type = "Gradle",
                codeContent = "plugins {\n    alias(libs.plugins.android.application)\n    alias(libs.plugins.kotlin.compose)\n}\n\nandroid {\n    namespace = \"com.example\"\n    compileSdk = 36\n}"
            ),
            ProjectFile(
                name = "AndroidManifest.xml",
                path = "app/src/main/AndroidManifest.xml",
                type = "XML",
                codeContent = "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n    <application\n        android:icon=\"@mipmap/ic_launcher\"\n        android:label=\"@string/app_name\">\n        <activity\n            android:name=\".MainActivity\"\n            android:exported=\"true\">\n            <intent-filter>\n                <action android:name=\"android.intent.action.MAIN\" />\n                <category android:name=\"android.intent.category.LAUNCHER\" />\n            </intent-filter>\n        </activity>\n    </application>\n</manifest>"
            ),
            ProjectFile(
                name = "README.md",
                path = "README.md",
                type = "Markdown",
                codeContent = "# Code Workspace\n\nEmpty repository workspace initialized successfully.\n\n## Instructions\nCopy and paste your project code from GitHub into the corresponding directories using the AI Studio code editor or file explorer."
            )
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Code Workspace", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("Branch: main • Ready for GitHub import", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { /* Refresh */ },
                        modifier = Modifier.testTag("refresh_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh Workspace")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            )
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.testTag("navigation_bar")
            ) {
                tabs.forEachIndexed { index, title ->
                    NavigationBarItem(
                        icon = {
                            when (index) {
                                0 -> Icon(Icons.Default.Dashboard, contentDescription = title)
                                1 -> Icon(Icons.Default.Code, contentDescription = title)
                                2 -> Icon(Icons.Default.CloudSync, contentDescription = title)
                                else -> Icon(Icons.Default.Settings, contentDescription = title)
                            }
                        },
                        label = { Text(title) },
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        modifier = Modifier.testTag("nav_item_$title")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> OverviewTab(
                    fileCount = sampleFiles.size,
                    onNavigateToFiles = { selectedTab = 1 },
                    onNavigateToGitHub = { selectedTab = 2 }
                )
                1 -> FilesTab(
                    files = sampleFiles,
                    selectedFile = selectedFile,
                    onFileSelected = { selectedFile = it },
                    onCloseDetail = { selectedFile = null }
                )
                2 -> GitHubGuideTab()
                3 -> SettingsTab()
            }
        }
    }
}

@Composable
fun OverviewTab(
    fileCount: Int,
    onNavigateToFiles: () -> Unit,
    onNavigateToGitHub: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("welcome_card"),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Workspace Initialized",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Your Android code workspace is fully set up and ready. You can now copy and paste your GitHub project files into this repository.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = onNavigateToGitHub,
                            modifier = Modifier.testTag("view_github_guide_btn")
                        ) {
                            Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("GitHub Guide")
                        }
                        OutlinedButton(
                            onClick = onNavigateToFiles,
                            modifier = Modifier.testTag("browse_files_btn")
                        ) {
                            Text("Browse Files ($fileCount)")
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Repository Status",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatCard(
                    title = "Active Branch",
                    value = "main",
                    icon = Icons.Default.CallSplit,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    title = "Project Files",
                    value = "$fileCount template",
                    icon = Icons.Default.InsertDriveFile,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "How to Copy Code from GitHub",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    BulletPoint("1. Open your GitHub repository in your browser.")
                    BulletPoint("2. Copy your source files, build files, and resources.")
                    BulletPoint("3. Paste them into the corresponding folders in the AI Studio file explorer on the left.")
                    BulletPoint("4. Click build or compile to test your project instantly!")
                }
            }
        }
    }
}

@Composable
fun StatCard(title: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = value, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun BulletPoint(text: String) {
    Row(modifier = Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text("• ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun FilesTab(
    files: List<ProjectFile>,
    selectedFile: ProjectFile?,
    onFileSelected: (ProjectFile) -> Unit,
    onCloseDetail: () -> Unit
) {
    Row(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(if (selectedFile != null) 0.5f else 1f)
                .fillMaxHeight()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(
                    text = "Project Files",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            items(files) { file ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onFileSelected(file) }
                        .testTag("file_item_${file.name}"),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (selectedFile == file)
                            MaterialTheme.colorScheme.primaryContainer
                        else
                            MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when (file.type) {
                                "Kotlin" -> Icons.Default.Code
                                "Gradle" -> Icons.Default.Build
                                "XML" -> Icons.Default.DataObject
                                else -> Icons.Default.Description
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = file.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(text = file.path, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (selectedFile != null) {
            Card(
                modifier = Modifier
                    .weight(0.5f)
                    .fillMaxHeight()
                    .padding(12.dp)
                    .testTag("file_detail_card"),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = selectedFile.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        IconButton(onClick = onCloseDetail, modifier = Modifier.testTag("close_detail_btn")) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                    Text(text = selectedFile.path, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = selectedFile.codeContent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GitHubGuideTab() {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "GitHub Integration & Code Copy",
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Follow these steps to bring your GitHub project code into this AI Studio workspace.",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            GuideStepCard(
                step = "1",
                title = "Open Your GitHub Repository",
                description = "Navigate to your GitHub repository where your Android project code or web code is stored."
            )
        }

        item {
            GuideStepCard(
                step = "2",
                title = "Copy Code or Structure",
                description = "You can copy individual source files (`.kt`, `.xml`, `build.gradle.kts`) or download your repository ZIP."
            )
        }

        item {
            GuideStepCard(
                step = "3",
                title = "Paste into AI Studio",
                description = "Use the built-in AI Studio file explorer in the code editor to paste your files into the exact directories."
            )
        }

        item {
            GuideStepCard(
                step = "4",
                title = "Build & Test Instantly",
                description = "AI Studio automatically compiles your Android project and refreshes the live streaming emulator preview."
            )
        }
    }
}

@Composable
fun GuideStepCard(step: String, title: String, description: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Text(text = step, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SettingsTab() {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "Workspace Settings",
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(text = "Application ID", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                    Text(text = "com.aistudio.codeworkspace.gitapp", fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = "Namespace", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                    Text(text = "com.example", fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = "Target SDK", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                    Text(text = "Android 36 (API 36)", fontSize = 13.sp)
                }
            }
        }
    }
}
