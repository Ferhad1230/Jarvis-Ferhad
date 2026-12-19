$ErrorActionPreference = 'Stop'
$scriptPath = Join-Path $PSScriptRoot 'Sync-JarvisApk.ps1'
$shell = (Get-Process -Id $PID).Path
$action = New-ScheduledTaskAction -Execute $shell -Argument ('-NoProfile -NonInteractive -File "' + $scriptPath + '"')
$trigger = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 5)
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -MultipleInstances IgnoreNew
Register-ScheduledTask -TaskName 'JARVIS APK Sync' -Action $action -Trigger $trigger -Settings $settings -Description 'Download the latest successful JARVIS APK build.' -Force | Out-Null
& $scriptPath
