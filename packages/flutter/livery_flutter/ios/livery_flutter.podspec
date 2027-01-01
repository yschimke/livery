version = File.read(File.join(__dir__, "../pubspec.yaml"))[/^version: *(\S+)/, 1]

# Livery's Kotlin for iOS is too large for pub.dev, so it is fetched from the release this package
# belongs to, and checked against the hash the package was published with.
system("sh", File.join(__dir__, "fetch-framework.sh"), version) or raise "LiveryEmbed.xcframework could not be fetched"

Pod::Spec.new do |s|
  s.name = "livery_flutter"
  s.version = version
  s.summary = "Livery cards in Flutter"
  s.homepage = "https://livery.coo.ee/"
  s.license = { :file => "../LICENSE" }
  s.author = "Yuri Schimke"
  s.source = { :path => "." }
  s.platform = :ios, "15.0"
  s.swift_version = "5.10"
  s.source_files = "Classes/**/*.swift"
  s.vendored_frameworks = "Frameworks/LiveryEmbed.xcframework"
  s.dependency "Flutter"
  # Compose Multiplatform is built for Apple silicon simulators only.
  s.pod_target_xcconfig = { "DEFINES_MODULE" => "YES", "EXCLUDED_ARCHS[sdk=iphonesimulator*]" => "i386 x86_64" }
  s.user_target_xcconfig = { "EXCLUDED_ARCHS[sdk=iphonesimulator*]" => "i386 x86_64" }
end
