#import "LiveryView.h"

#import <react/renderer/components/LiverySpec/ComponentDescriptors.h>
#import <react/renderer/components/LiverySpec/EventEmitters.h>
#import <react/renderer/components/LiverySpec/Props.h>
#import <react/renderer/components/LiverySpec/RCTComponentViewHelpers.h>

#if __has_include(<LiveryReactNative/LiveryReactNative-Swift.h>)
#import <LiveryReactNative/LiveryReactNative-Swift.h>
#else
#import "LiveryReactNative-Swift.h"
#endif

using namespace facebook::react;

/// React Native's props and events for a LiveryHostView, which does the work.
@interface LiveryView () <RCTLiveryViewViewProtocol>
@end

@implementation LiveryView {
  LiveryHostView *_host;
}

+ (ComponentDescriptorProvider)componentDescriptorProvider
{
  return concreteComponentDescriptorProvider<LiveryViewComponentDescriptor>();
}

- (instancetype)initWithFrame:(CGRect)frame
{
  if (self = [super initWithFrame:frame]) {
    static const auto defaultProps = std::make_shared<const LiveryViewProps>();
    _props = defaultProps;
    _host = [[LiveryHostView alloc] initWithFrame:self.bounds];
    __weak LiveryView *weakSelf = self;
    _host.onMessage = ^(NSString *message) {
      [weakSelf send:message];
    };
    self.contentView = _host;
  }
  return self;
}

- (void)send:(NSString *)message
{
  if (auto emitter = std::static_pointer_cast<const LiveryViewEventEmitter>(_eventEmitter)) {
    emitter->onLiveryMessage({.message = std::string([message UTF8String])});
  }
}

- (void)updateProps:(const Props::Shared &)props oldProps:(const Props::Shared &)oldProps
{
  const auto &next = *std::static_pointer_cast<const LiveryViewProps>(props);
  [super updateProps:props oldProps:oldProps];
  if (!next.request.empty()) {
    [_host showWithSession:next.session request:[NSString stringWithUTF8String:next.request.c_str()]];
  }
}

- (void)prepareForRecycle
{
  [super prepareForRecycle];
  [_host recycle];
}

@end
