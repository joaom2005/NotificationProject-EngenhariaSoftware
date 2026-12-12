$env:NOTIFICATION_CLIENT_A_SECRET = "TdeZWn44a8znudlnYTTNITodST2IXImeOIqx9bfXOOIQu4iUP0MFg5A91jByVwoS5wuhpSiGfKxyFMyTiB5mAo"

$env:NOTIFICATION_CLIENT_A_KEY = "teste-a"
java test-applications/client-a-console/ClientA.java send HIGH
$id = Read-Host "Introduz o ID devolvido pelo envio"
java test-applications/client-a-console/ClientA.java status $id