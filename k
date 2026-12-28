.github/workflows/build.yml
name: Gerar APK
on: [push, workflow_dispatch]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'
      - run: |
          unzip -o -j arquivos.zip
          mkdir -p src/main/java/app/pococam
          cp AndroidManifest.xml src/main/
          cp MainActivity.java src/main/java/app/pococam/
          gradle assembleDebug
      - uses: actions/upload-artifact@v4
        with:
          name: poco-cam
          path: build/outputs/apk/debug/*.apk
          
