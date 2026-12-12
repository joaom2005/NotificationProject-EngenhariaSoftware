# Start listen in background only if not already running
$alreadyRunning = Get-CimInstance Win32_Process -Filter "Name='java.exe'" |
        Where-Object { $_.CommandLine -like '*ClientB.java listen*' }

if (-not $alreadyRunning) {
    $env:NOTIFICATION_CLIENT_B_SECRET = "VLxUAgGnUp4uBHdjNmIbSH1oGbRLs4vLAqa04bHmeG4WE2qARI7qC3g967rjWPF4vObIoidZnqo487VebhQpXl"
    Start-Process -FilePath "java" -ArgumentList "test-applications/client-b-webhook/ClientB.java","listen"
    Start-Sleep -Seconds 2   # give it time to bind
}

# Continue with the rest
$env:NOTIFICATION_CLIENT_B_KEY = "teste-b"
java test-applications/client-b-webhook/ClientB.java send
$id = Read-Host "Introduz o ID devolvido pelo envio"
java test-applications/client-b-webhook/ClientB.java status $id   