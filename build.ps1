#Requires -Version 7.4
param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$AndroidSdk = $env:ANDROID_HOME
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = $PSScriptRoot
$sdk = if ($AndroidSdk) { $AndroidSdk } else { Join-Path $root 'build/sdk' }
$jdk = if ($JavaHome) { Join-Path $JavaHome 'bin' } else {
    Split-Path (Get-Command javac.exe -ErrorAction Stop).Source
}
$java21 = Join-Path $jdk 'java.exe'
$tools = Join-Path $sdk 'build-tools/36.0.0'
$build = Join-Path $root 'build'
$output = Join-Path $root 'output'
$run = Join-Path $build ([Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $build, $output, "$run/classes", "$run/dex" | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem

if (!(Test-Path "$tools/aapt2.exe")) {
    $extractedTools = Get-ChildItem "$build/build-tools-extracted" -Recurse -Filter aapt2.exe -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (!$extractedTools) {
        [xml]$repository = (Invoke-WebRequest 'https://dl.google.com/android/repository/repository2-3.xml').Content
        $buildPackage = $repository.SelectSingleNode("//*[local-name()='remotePackage' and @path='build-tools;36.0.0']")
        $windowsArchive = $buildPackage.SelectSingleNode(".//*[local-name()='archive'][*[local-name()='host-os']='windows']")
        $relativeUrl = $windowsArchive.SelectSingleNode(".//*[local-name()='url']").InnerText
        Invoke-WebRequest "https://dl.google.com/android/repository/$relativeUrl" -OutFile "$build/build-tools.zip"
        Expand-Archive "$build/build-tools.zip" "$build/build-tools-extracted" -Force
        $extractedTools = Get-ChildItem "$build/build-tools-extracted" -Recurse -Filter aapt2.exe |
            Select-Object -First 1
    }
    $tools = $extractedTools.Directory.FullName
}

$platform = Join-Path $sdk 'platforms/android-36/android.jar'
if (!(Test-Path $platform)) {
    $platform = Join-Path $build 'android-36.jar'
    if (!(Test-Path $platform)) {
        [xml]$repository = (Invoke-WebRequest 'https://dl.google.com/android/repository/repository2-3.xml').Content
        $platformPackage = $repository.SelectSingleNode("//*[local-name()='remotePackage' and @path='platforms;android-36']")
        $relativeUrl = $platformPackage.SelectSingleNode(".//*[local-name()='complete']/*[local-name()='url']").InnerText
        Invoke-WebRequest "https://dl.google.com/android/repository/$relativeUrl" -OutFile "$build/platform.zip"
        $zip = [IO.Compression.ZipFile]::OpenRead("$build/platform.zip")
        try {
            $entry = $zip.Entries | Where-Object { $_.FullName -match '/android\.jar$' } | Select-Object -First 1
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $platform, $true)
        } finally { $zip.Dispose() }
    }
}

$libraries = foreach ($name in 'api','provider','shared','aidl') {
    $jar = "$build/$name.jar"
    if (!(Test-Path $jar)) {
        Invoke-WebRequest "https://repo.maven.apache.org/maven2/dev/rikka/shizuku/$name/13.1.5/$name-13.1.5.aar" -OutFile "$build/$name.aar"
        $zip = [IO.Compression.ZipFile]::OpenRead("$build/$name.aar")
        try { [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('classes.jar'), $jar, $true) }
        finally { $zip.Dispose() }
    }
    $jar
}
$annotation = "$build/annotation.jar"
if (!(Test-Path $annotation)) {
    Invoke-WebRequest 'https://dl.google.com/dl/android/maven2/androidx/annotation/annotation/1.3.0/annotation-1.3.0.jar' -OutFile $annotation
}

$sources = @(Get-ChildItem "$root/src" -Recurse -Filter '*.java' | ForEach-Object FullName)
& "$jdk/javac.exe" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$platform;$tools/core-lambda-stubs.jar" -classpath (($libraries + $annotation) -join ';') -d "$run/classes" $sources
& "$jdk/jar.exe" cf "$run/app.jar" -C "$run/classes" .
& $java21 -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --min-api 36 --lib $platform --output "$run/dex" "$run/app.jar" $libraries
& "$tools/aapt2.exe" link -I $platform --manifest "$root/AndroidManifest.xml" -o "$run/unsigned.apk"
# aapt2 links the app manifest directly, so it does not merge the Shizuku AAR manifest.
$manifestDump = & "$tools/aapt2.exe" dump xmltree --file AndroidManifest.xml "$run/unsigned.apk"
foreach ($entry in 'moe.shizuku.manager.permission.API_V23', 'moe.shizuku.client.V3_SUPPORT',
        'rikka.shizuku.ShizukuProvider') {
    if (!($manifestDump | Select-String -SimpleMatch $entry -Quiet)) {
        throw "Missing Shizuku manifest entry in APK: $entry"
    }
}
$apk = [IO.Compression.ZipFile]::Open("$run/unsigned.apk", [IO.Compression.ZipArchiveMode]::Update)
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apk, "$run/dex/classes.dex", 'classes.dex') | Out-Null
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apk, "$root/licenses/Shizuku-API.txt", 'assets/licenses/Shizuku-API.txt') | Out-Null
}
finally { $apk.Dispose() }
& "$tools/zipalign.exe" -f 4 "$run/unsigned.apk" "$run/aligned.apk"
if (!(Test-Path "$build/local.keystore")) {
    & "$jdk/keytool.exe" -genkeypair -keystore "$build/local.keystore" -storepass android -keypass android -alias local -dname 'CN=SIM Keepalive' -keyalg RSA -keysize 2048 -validity 10000
}
& $java21 -jar "$tools/lib/apksigner.jar" sign --ks "$build/local.keystore" --ks-key-alias local --ks-pass pass:android --key-pass pass:android --out "$output/SIM-Keepalive.apk" "$run/aligned.apk"
& $java21 -jar "$tools/lib/apksigner.jar" verify --verbose "$output/SIM-Keepalive.apk"
