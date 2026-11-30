$env:NOTIFICATION_CLIENT_B_KEY = "teste-b"
java test-applications/client-b-webhook/ClientB.java send
$id = Read-Host "Introduz o ID devolvido pelo envio"
java test-applications/client-b-webhook/ClientB.java status $id