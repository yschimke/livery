#import "LiveryModule.h"

#if __has_include(<LiveryReactNative/LiveryReactNative-Swift.h>)
#import <LiveryReactNative/LiveryReactNative-Swift.h>
#else
#import "LiveryReactNative-Swift.h"
#endif

@implementation LiveryModule {
  LiveryBridge *_bridge;
}

RCT_EXPORT_MODULE(Livery)

- (instancetype)init
{
  if (self = [super init]) {
    _bridge = [LiveryBridge new];
    __weak LiveryModule *weakSelf = self;
    [_bridge listen:^(NSInteger session, NSString *event) {
      [weakSelf emitOnLiveryEvent:@{@"session" : @(session), @"event" : event}];
    }];
  }
  return self;
}

- (void)invalidate
{
  [_bridge stop];
}

- (void)call:(NSString *)method args:(NSString *)args resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [_bridge call:method
           args:args
           done:^(NSString *result, NSString *error) {
             if (error != nil) {
               reject(@"livery", error, nil);
             } else {
               resolve(result);
             }
           }];
}

- (std::shared_ptr<facebook::react::TurboModule>)getTurboModule:(const facebook::react::ObjCTurboModule::InitParams &)params
{
  return std::make_shared<facebook::react::NativeLiverySpecJSI>(params);
}

@end
