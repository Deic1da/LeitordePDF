# Leitor de PDF (Android)

App Android focado em leitura de PDF com desempenho, navegacao por pagina e biblioteca local.

## Funcionalidades
- Abertura de PDF local.
- Integracao com "Abrir com..." para arquivos PDF de outros apps.
- Biblioteca com abas:
  - `Recentes` (ordem por ultimo aberto).
  - `Todos os PDFs` (ordem do mais novo para o mais antigo).
- Atualizacao por gesto de puxar para baixo.
- Leitura com:
  - indicador lateral de pagina.
  - ir para pagina por numero.
  - gesto de segurar e arrastar no indicador para navegar rapido.
  - zoom com pinca, pan e duplo toque.
- Compartilhamento do PDF aberto.
- Tema escuro como padrao.

## Stack
- Kotlin
- Android Views + ViewBinding
- RecyclerView
- Material Components
- Coroutines
- PdfRenderer

## Requisitos
- Android Studio atualizado
- JDK 11
- SDK Android conforme `compileSdk` do projeto

## Como rodar em debug
```powershell
.\gradlew.bat assembleDebug
```

APK gerado em:
`app\build\outputs\apk\debug\app-debug.apk`

## Build release assinado
No Android Studio:
1. `Build` -> `Generate Signed App Bundle / APK`.
2. Escolha `APK`.
3. Selecione ou crie uma keystore.
4. Build type `release`.
5. Marque pelo menos `V1` e `V2` na assinatura.

## Permissoes importantes
- Em Android 11+ o app pode pedir acesso ampliado a arquivos para listar todos os PDFs do dispositivo.
- Se o usuario negar, a aba `Todos os PDFs` pode ficar vazia.

## Limitacoes atuais
- O app renderiza apenas PDF internamente.
- DOCX/PPTX nao sao convertidos internamente.

## Estrutura principal
- `app/src/main/java/com/melqui/leitordepdf/MainActivity.kt`: biblioteca e listagem.
- `app/src/main/java/com/melqui/leitordepdf/ReaderActivity.kt`: tela de leitura.
- `app/src/main/java/com/melqui/leitordepdf/PdfDocumentController.kt`: renderizacao com cache.
- `app/src/main/java/com/melqui/leitordepdf/ZoomableImageView.kt`: zoom/pan/duplo toque.

## Configuracao Git (primeira vez)
Se o repositorio remoto ainda nao foi conectado:
```powershell
git remote add origin <URL_DO_REPOSITORIO>
git branch -M main
git add .
git commit -m "chore: setup inicial do projeto"
git push -u origin main
```

