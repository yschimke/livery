require "json"

package = JSON.parse(File.read(File.join(__dir__, "package.json")))

# Livery's Kotlin for iOS is too large for npm, so it is fetched from the release this package
# belongs to, and checked against the hash the package was published with.
system("sh", File.join(__dir__, "ios/fetch-framework.sh"), package["version"]) or raise "LiveryEmbed.xcframework could not be fetched"

Pod::Spec.new do |s|
  s.name = "LiveryReactNative"
  s.version = package["version"]
  s.summary = package["description"]
  s.homepage = "https://livery.coo.ee/"
  s.license = package["license"]
  s.author = "Yuri Schimke"
  s.source = { :git => "https://github.com/yschimke/livery.git", :tag => "v#{s.version}" }
  s.platforms = { :ios => "15.1" }
  s.swift_version = "5.10"
  s.source_files = "ios/*.{h,mm,swift}"
  s.private_header_files = "ios/*.h"
  s.vendored_frameworks = "ios/Frameworks/LiveryEmbed.xcframework"
  s.pod_target_xcconfig = {
    "DEFINES_MODULE" => "YES",
    # Compose Multiplatform is built for Apple silicon simulators only.
    "EXCLUDED_ARCHS[sdk=iphonesimulator*]" => "x86_64",
  }
  s.user_target_xcconfig = { "EXCLUDED_ARCHS[sdk=iphonesimulator*]" => "x86_64" }
  install_modules_dependencies(s)
end
