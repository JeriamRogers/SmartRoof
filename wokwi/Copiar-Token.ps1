$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$config = Get-Content -LiteralPath (Join-Path $project 'app\google-services.json') -Raw | ConvertFrom-Json
$key = $config.client[0].api_key[0].current_key
$account = Import-Clixml -LiteralPath (Join-Path $env:LOCALAPPDATA 'SmartRoofDemo\dispositivo.xml')
$body = @{
    email = $account.UserName
    password = $account.GetNetworkCredential().Password
    returnSecureToken = $true
} | ConvertTo-Json -Compress
try {
    $result = Invoke-RestMethod -Method Post -ContentType 'application/json' -Body $body -Uri "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$key"
} catch {
    throw 'Firebase Authentication no emitió un token. Comprueba la red y la cuenta del dispositivo.'
}
if (!$result.idToken) { throw 'Firebase no devolvió el token temporal.' }
$token = $result.idToken
try {
    Invoke-RestMethod -Method Get -Uri "https://smartroof-8f5c0-default-rtdb.firebaseio.com/roof/command.json?auth=$token" | Out-Null
} catch {
    throw 'Firebase Database no aceptó la identidad del dispositivo.'
}
Set-Clipboard -Value "TOKEN|$token"
Write-Output 'Token temporal validado y copiado. Pégalo en el monitor serial de Wokwi y pulsa Enter.'
