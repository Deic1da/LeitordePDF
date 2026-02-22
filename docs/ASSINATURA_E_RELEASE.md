# Assinatura e Release

## Keystore
- Use uma keystore unica para o app.
- Guarde arquivo e senhas em local seguro.
- Sem a mesma chave voce nao consegue atualizar o app publicado.

## Campos na tela de assinatura (Android Studio)
- `Key store path`: caminho do arquivo `.jks` ou `.keystore`.
- `Key store password`: senha da keystore.
- `Key alias`: alias existente dentro da keystore.
- `Key password`: senha da chave do alias.

## Erro comum
`No key with alias ... found in keystore ...`

Causas comuns:
- alias digitado diferente do alias real.
- caminho aponta para pasta e nao para o arquivo da keystore.

Validar aliases:
```powershell
keytool -list -v -keystore "CAMINHO_DA_KEYSTORE"
```

## Build release por terminal
```powershell
.\gradlew.bat assembleRelease
```

APK de saida:
`app\build\outputs\apk\release\app-release.apk`

