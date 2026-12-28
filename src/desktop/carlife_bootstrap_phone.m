/* SPDX-License-Identifier: Apache-2.0 */
#import <Foundation/Foundation.h>
#import <AppKit/AppKit.h>
#import <IOBluetooth/IOBluetooth.h>

static const char *ServiceUUID = "a45bc7e5-bb50-4949-9de1-f78299cf6d78";
static NSTimeInterval Clock(void) { return NSProcessInfo.processInfo.systemUptime; }
static void Event(NSString *kind, NSString *detail) {
    NSData *data = [NSJSONSerialization dataWithJSONObject:@{@"event":kind,@"detail":detail,@"at":@([[NSDate date] timeIntervalSince1970])}
        options:0 error:nil];
    puts([[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding].UTF8String);
}

// The returned target starts with field 1 (UTF-8 P2P name); bounded varint length.
static NSString *FirstString(NSData *body) {
    const uint8_t *b=body.bytes; NSUInteger size=body.length;
    if (size<2 || b[0]!=10) return nil;
    NSUInteger at=1; uint32_t count=0; int shift=0;
    while (at<size && shift<28) {
        uint8_t byte=b[at++]; count|=(uint32_t)(byte&127)<<shift;
        if (!(byte&128)) {
            if (count>128 || count>size-at) return nil;
            return [[NSString alloc] initWithBytes:b+at length:count encoding:NSUTF8StringEncoding];
        }
        shift+=7;
    }
    return nil;
}

@interface BootstrapPhone : NSObject <IOBluetoothRFCOMMChannelDelegate>
@property(nonatomic,strong) IOBluetoothDevice *device;
@property(nonatomic,strong) IOBluetoothRFCOMMChannel *channel;
@property(nonatomic,strong) NSMutableData *buffer;
@property(nonatomic,strong) IOBluetoothSDPServiceRecord *published;
@property(nonatomic,strong) IOBluetoothUserNotification *registration;
@property(nonatomic) BOOL ready, done, opened, gotInfo, gotTarget;
@property(nonatomic) int result, acknowledgements;
@property(nonatomic) NSTimeInterval targetAt;
@property(nonatomic) NSTimeInterval started, linkedAt, lastAck, lastPing, duration;
- (void)finish:(int)code message:(NSString *)message;
@end

@implementation BootstrapPhone
- (void)finish:(int)code message:(NSString *)message {
    if (self.done) return;
    self.done = YES; self.result = code;
    Event(code ? @"failed" : @"complete", message);
    [self.registration unregister]; [self.published removeServiceRecord];
    [self.channel closeChannel];
}
- (void)listen {
    uuid_t bytes; [[[NSUUID alloc] initWithUUIDString:@(ServiceUUID)] getUUIDBytes:bytes];
    IOBluetoothSDPUUID *uuid = [IOBluetoothSDPUUID uuidWithBytes:bytes length:16];
    NSDictionary *channelNumber = @{@"DataElementType":@1,@"DataElementSize":@1,@"DataElementValue":@22};
    NSDictionary *attributes = @{
        @"0001 - ServiceClassIDList":@[uuid],
        @"0004 - ProtocolDescriptorList":@[@[[IOBluetoothSDPUUID uuid16:0x0100]],@[[IOBluetoothSDPUUID uuid16:0x0003],channelNumber]],
        @"0100 - ServiceName":@"carlife",
        @"LocalAttributes":@{@"Persistent":@NO}
    };
    self.published = [IOBluetoothSDPServiceRecord publishedServiceRecordWithDictionary:attributes];
    BluetoothRFCOMMChannelID channelID = 0;
    IOReturn registered = self.published ? [self.published getRFCOMMChannelID:&channelID] : kIOReturnError;
    if (!self.published || registered != kIOReturnSuccess || channelID != 22) {
        [self finish:2 message:[NSString stringWithFormat:@"Temporary service unavailable: record=%d status=0x%x channel=%u",self.published!=nil,registered,channelID]]; return;
    }
    self.registration = [IOBluetoothRFCOMMChannel registerForChannelOpenNotifications:self
        selector:@selector(incoming:channel:) withChannelID:channelID direction:kIOBluetoothUserNotificationChannelDirectionIncoming];
    if (!self.registration) { [self finish:2 message:@"Could not listen for the Bluetooth test peer"]; return; }
    Event(@"listening",[NSString stringWithFormat:@"Temporary channel %u; select this Mac and start Bluetooth bootstrap in 06Life",channelID]);
}
- (void)incoming:(IOBluetoothUserNotification *)notification channel:(IOBluetoothRFCOMMChannel *)channel {
    Event(@"incoming", @"Received an RFCOMM channel-open notification");
    if (self.done || self.opened || [[[channel getDevice] addressString] caseInsensitiveCompare:self.device.addressString] != NSOrderedSame) {
        [channel closeChannel]; return;
    }
    self.channel = channel;
    IOReturn status = [channel setDelegate:self];
    if (status != kIOReturnSuccess) { [self finish:2 message:@"Could not receive from the test peer"]; return; }
    [self rfcommChannelOpenComplete:channel status:kIOReturnSuccess];
}
- (BOOL)send:(uint32_t)type body:(NSData *)body {
    uint16_t n = body.length;
    uint8_t head[8] = {n>>8,n&255,0,0,(type>>24)&255,(type>>16)&255,(type>>8)&255,type&255};
    NSMutableData *frame=[NSMutableData dataWithBytes:head length:8]; [frame appendData:body];
    IOReturn result=[self.channel writeSync:(void *)frame.bytes length:frame.length];
    if (result != kIOReturnSuccess) [self finish:2 message:@"CarLife Bluetooth write failed"];
    else Event(@"tx",[NSString stringWithFormat:@"0x%08x (%u bytes)",type,n]);
    return result == kIOReturnSuccess;
}
- (void)rfcommChannelOpenComplete:(IOBluetoothRFCOMMChannel *)channel status:(IOReturn)status {
    if (self.done || (self.opened && channel == self.channel && status == kIOReturnSuccess)) return;
    self.channel=channel;
    if (status != kIOReturnSuccess) { [self finish:2 message:@"RFCOMM rejected"]; return; }
    self.opened=YES; self.linkedAt=Clock();
    Event(@"connected",@"Simulated phone: requesting real CarLife wireless information");
    [self send:0x100001 body:[NSData data]];
}
- (void)rfcommChannelData:(IOBluetoothRFCOMMChannel *)channel data:(void *)pointer length:(size_t)length {
    if (self.done) return;
    [self.buffer appendBytes:pointer length:length];
    while (self.buffer.length >= 8 && !self.done) {
        const uint8_t *b=self.buffer.bytes;
        uint16_t n=((uint16_t)b[0]<<8)|b[1];
        uint32_t type=((uint32_t)b[4]<<24)|((uint32_t)b[5]<<16)|((uint32_t)b[6]<<8)|b[7];
        if (n>4096 || b[2] || b[3]) { [self finish:2 message:@"Invalid CarLife header"]; return; }
        if (self.buffer.length < 8+n) return;
        NSData *body=[self.buffer subdataWithRange:NSMakeRange(8,n)];
        [self.buffer replaceBytesInRange:NSMakeRange(0,8+n) withBytes:NULL length:0];
        Event(@"rx",[NSString stringWithFormat:@"0x%08x (%u bytes)",type,n]);
        if (type == 0x108002) {
            const uint8_t expected[]={8,3,16,1};
            if (![body isEqualToData:[NSData dataWithBytes:expected length:4]]) {
                [self finish:2 message:@"Unexpected capability bytes; inspect protocol reference"]; return;
            }
            self.gotInfo=YES; [self send:0x100004 body:[NSData data]];
        } else if (type == 0x108005) {
            NSString *name=FirstString(body);
            if (!self.gotInfo || !name.length) { [self finish:2 message:@"Missing real P2P device name"]; return; }
            self.gotTarget=YES; self.targetAt=Clock();
            Event(@"target",name);
        } else if (type == 0x108006) {
            if (!self.gotTarget || body.length) { [self finish:2 message:@"IP requested before target information"]; return; }
            self.acknowledgements++;
            // This Mac has NOT joined the P2P group. Never manufacture a phone IP.
            uint8_t empty[]={10,0}; [self send:0x100007 body:[NSData dataWithBytes:empty length:2]];
            Event(@"ip_pending",@"No P2P address; simulated phone returns an empty IP");
        } else { [self finish:2 message:@"Unexpected bootstrap message"]; return; }
    }
}
- (void)rfcommChannelClosed:(IOBluetoothRFCOMMChannel *)channel {
    if (!self.done) [self finish:2 message:@"Receiver closed the CarLife bootstrap connection"];
}
- (void)tick {
    if (self.done) return;
    NSTimeInterval now=Clock();
    if (!self.opened && now-self.started>90) { [self finish:2 message:@"Bluetooth connection timed out"]; return; }
    if (self.opened && now-self.linkedAt>self.duration) { [self finish:2 message:@"CarLife information exchange timed out"]; return; }
    if (self.gotTarget && self.acknowledgements>=2 && now-self.targetAt>4) {
        [self finish:0 message:@"PASS: CarLife wireless/target/IP-request messages over real Bluetooth. Wi-Fi joining, valid phone IP, authorization and projection were NOT tested."];
    }
}

@end

int main(int argc, const char *argv[]) {
    @autoreleasepool {
        setbuf(stdout,NULL);
        NSString *peerName = nil; double seconds = 25; BOOL list = NO;
        for (int i=1;i<argc;i++) {
            NSString *arg = @(argv[i]);
            if ([arg isEqualToString:@"--list"]) list = YES;
            else if ([arg isEqualToString:@"--listen"]) continue;
            else if ([arg isEqualToString:@"--peer"] && i+1<argc) peerName = @(argv[++i]);
            else if ([arg isEqualToString:@"--seconds"] && i+1<argc) seconds = atof(argv[++i]);
            else { fprintf(stderr,"Usage: carlife-bootstrap-phone --list | --peer 'Paired name' [--seconds 60]\n"); return 2; }
        }
        if ((!list && !peerName) || seconds < 6 || seconds > 600) { fprintf(stderr,"Choose a paired peer and duration from 6 to 600 seconds.\n"); return 2; }
        [NSApplication sharedApplication];
        [NSApp setActivationPolicy:NSApplicationActivationPolicyProhibited];
        NSArray *devices = [IOBluetoothDevice pairedDevices];
        NSMutableArray *matches = [NSMutableArray array];
        NSMutableSet *seen = [NSMutableSet set];
        for (IOBluetoothDevice *device in devices) {
            NSString *actual = [[device.addressString stringByReplacingOccurrencesOfString:@"-" withString:@":"] lowercaseString];
            if (!actual || [seen containsObject:actual]) continue;
            [seen addObject:actual];
            if (list) Event(@"paired",device.name ?: @"Unnamed device");
            NSString *requested = [[peerName stringByReplacingOccurrencesOfString:@"-" withString:@":"] lowercaseString];
            if ([device.name isEqualToString:peerName] || (requested && [actual isEqualToString:requested]))
                [matches addObject:device];
        }
        if (list) return 0;
        if (matches.count != 1) { Event(@"failed",@"Expected exactly one paired device with that name/address. Pair in system Bluetooth settings first."); return 2; }
        BootstrapPhone *client = [BootstrapPhone new];
        client.device = [IOBluetoothDevice deviceWithAddressString:((IOBluetoothDevice *)matches.firstObject).addressString];
        client.buffer = [NSMutableData data]; client.started=Clock(); client.duration=seconds;
        Event(@"start",[NSString stringWithFormat:@"Waiting for paired peer %@",client.device.name]);
        [NSTimer scheduledTimerWithTimeInterval:0.1 repeats:NO block:^(NSTimer *timer) {
            IOReturn reset = [client.device closeConnection];
            Event(@"reset",[NSString stringWithFormat:@"Released selected peer's previous baseband link: 0x%x",reset]);
            [NSTimer scheduledTimerWithTimeInterval:0.7 repeats:NO block:^(NSTimer *later) { [client listen]; }];
        }];
        [NSTimer scheduledTimerWithTimeInterval:0.1 repeats:YES block:^(NSTimer *timer) {
            [client tick];
            if (client.done) exit(client.result);
        }];
        [NSApp run];
        return client.result;
    }
}
