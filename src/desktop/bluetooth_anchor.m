/* SPDX-License-Identifier: Apache-2.0 */
#import <Foundation/Foundation.h>
#import <AppKit/AppKit.h>
#import <IOBluetooth/IOBluetooth.h>

static const char *ServiceUUID = "f4b6c831-626a-4d90-a41c-06ca57000001";
static NSTimeInterval Clock(void) { return NSProcessInfo.processInfo.systemUptime; }
static void Event(NSString *kind, NSString *detail) {
    NSData *data = [NSJSONSerialization dataWithJSONObject:@{@"event":kind,@"detail":detail}
        options:0 error:nil];
    puts([[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding].UTF8String);
}

@interface AnchorPeer : NSObject <IOBluetoothRFCOMMChannelDelegate>
@property(nonatomic,strong) IOBluetoothDevice *device;
@property(nonatomic,strong) IOBluetoothRFCOMMChannel *channel;
@property(nonatomic,strong) NSMutableData *buffer;
@property(nonatomic,strong) IOBluetoothSDPServiceRecord *published;
@property(nonatomic,strong) IOBluetoothUserNotification *registration;
@property(nonatomic) BOOL ready, done, opened;
@property(nonatomic) int result, acknowledgements;
@property(nonatomic) uint32_t sequence, pending;
@property(nonatomic) NSTimeInterval started, linkedAt, lastAck, lastPing, duration;
- (void)finish:(int)code message:(NSString *)message;
@end

@implementation AnchorPeer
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
    NSDictionary *channelNumber = @{@"DataElementType":@1,@"DataElementSize":@1,@"DataElementValue":@21};
    NSDictionary *attributes = @{
        @"0001 - ServiceClassIDList":@[uuid],
        @"0004 - ProtocolDescriptorList":@[@[[IOBluetoothSDPUUID uuid16:0x0100]],@[[IOBluetoothSDPUUID uuid16:0x0003],channelNumber]],
        @"0100 - ServiceName":@"06Life Bluetooth Test",
        @"LocalAttributes":@{@"Persistent":@NO}
    };
    self.published = [IOBluetoothSDPServiceRecord publishedServiceRecordWithDictionary:attributes];
    BluetoothRFCOMMChannelID channelID = 0;
    IOReturn registered = self.published ? [self.published getRFCOMMChannelID:&channelID] : kIOReturnError;
    if (!self.published || registered != kIOReturnSuccess || channelID != 21) {
        [self finish:2 message:[NSString stringWithFormat:@"Temporary service unavailable: record=%d status=0x%x channel=%u",self.published!=nil,registered,channelID]]; return;
    }
    self.registration = [IOBluetoothRFCOMMChannel registerForChannelOpenNotifications:self
        selector:@selector(incoming:channel:) withChannelID:channelID direction:kIOBluetoothUserNotificationChannelDirectionIncoming];
    if (!self.registration) { [self finish:2 message:@"Could not listen for the Bluetooth test peer"]; return; }
    Event(@"listening",[NSString stringWithFormat:@"Temporary channel %u; select this Mac and tap Connect on the phone",channelID]);
}
- (void)incoming:(IOBluetoothUserNotification *)notification channel:(IOBluetoothRFCOMMChannel *)channel {
    if (self.done || self.opened || ![[[channel getDevice] addressString] isEqualToString:self.device.addressString]) {
        [channel closeChannel]; return;
    }
    self.channel = channel;
    IOReturn status = [channel setDelegate:self];
    if (status != kIOReturnSuccess) { [self finish:2 message:@"Could not receive from the test peer"]; return; }
    [self rfcommChannelOpenComplete:channel status:kIOReturnSuccess];
}
- (BOOL)send:(uint8_t)type sequence:(uint32_t)sequence {
    uint8_t bytes[10] = {48,54,66,84,1,type,(sequence>>24)&255,(sequence>>16)&255,(sequence>>8)&255,sequence&255};
    IOReturn status = [self.channel writeSync:bytes length:sizeof(bytes)];
    if (status != kIOReturnSuccess) [self finish:2 message:[NSString stringWithFormat:@"Bluetooth write failed: 0x%x",status]];
    return status == kIOReturnSuccess;
}
- (void)rfcommChannelOpenComplete:(IOBluetoothRFCOMMChannel *)channel status:(IOReturn)status {
    if (self.done || (self.opened && channel == self.channel && status == kIOReturnSuccess)) return;
    self.channel = channel;
    if (status != kIOReturnSuccess) { [self finish:2 message:[NSString stringWithFormat:@"RFCOMM rejected: 0x%x",status]]; return; }
    self.opened = YES; self.linkedAt = Clock(); self.lastAck = self.linkedAt;
    Event(@"connected",@"RFCOMM connected; waiting for 06Life handshake");
    [self send:1 sequence:0];
}
- (void)rfcommChannelData:(IOBluetoothRFCOMMChannel *)channel data:(void *)dataPointer length:(size_t)dataLength {
    if (self.done) return;
    [self.buffer appendBytes:dataPointer length:dataLength];
    while (self.buffer.length >= 10 && !self.done) {
        const uint8_t *b = self.buffer.bytes;
        uint8_t type = b[5]; uint32_t sequence = ((uint32_t)b[6]<<24)|((uint32_t)b[7]<<16)|((uint32_t)b[8]<<8)|b[9];
        if (memcmp(b,"06BT",4) || b[4]!=1 || type<1 || type>3 || sequence>INT32_MAX || (type==1 && sequence)) {
            [self finish:2 message:@"Unexpected data; peer is not the 06Life diagnostic protocol"]; return;
        }
        [self.buffer replaceBytesInRange:NSMakeRange(0,10) withBytes:NULL length:0];
        if (type == 1) {
            if (self.ready) { [self finish:2 message:@"Duplicate hello"]; return; }
            self.ready = YES; Event(@"ready",@"Both diagnostic endpoints identified");
        } else if (!self.ready) { [self finish:2 message:@"Peer sent data before hello"]; return; }
        else if (type == 2) [self send:3 sequence:sequence];
        else if (self.pending && sequence == self.pending) {
            self.pending = 0; self.lastAck = Clock(); self.acknowledgements++;
            Event(@"ack",[NSString stringWithFormat:@"count=%d elapsed=%.1fs",self.acknowledgements,self.lastAck-self.linkedAt]);
        }
    }
}
- (void)rfcommChannelClosed:(IOBluetoothRFCOMMChannel *)channel {
    if (!self.done) [self finish:2 message:@"Remote endpoint closed the test connection"];
}
- (void)tick {
    if (self.done) return;
    NSTimeInterval now = Clock();
    if (!self.opened && now-self.started > 120) { [self finish:2 message:@"Bluetooth connection timed out"]; return; }
    if (self.opened && !self.ready && now-self.linkedAt > 10) { [self finish:2 message:@"06Life handshake timed out"]; return; }
    if (!self.ready) return;
    if (now-self.lastAck > 15) { [self finish:2 message:@"No heartbeat reply for 15 seconds"]; return; }
    if (now-self.linkedAt >= self.duration) {
        [self finish:self.acknowledgements>=2 ? 0 : 2 message:[NSString stringWithFormat:@"Test ended after %.1fs with %d replies",now-self.linkedAt,self.acknowledgements]]; return;
    }
    if (!self.pending && now-self.lastPing >= 3) {
        self.sequence++; self.pending=self.sequence; self.lastPing=now;
        [self send:2 sequence:self.sequence];
    }
}
@end

int main(int argc, const char *argv[]) {
    @autoreleasepool {
        setbuf(stdout,NULL);
        NSString *peerName = nil; double seconds = 60; BOOL list = NO;
        for (int i=1;i<argc;i++) {
            NSString *arg = @(argv[i]);
            if ([arg isEqualToString:@"--list"]) list = YES;
            else if ([arg isEqualToString:@"--listen"]) continue;
            else if ([arg isEqualToString:@"--peer"] && i+1<argc) peerName = @(argv[++i]);
            else if ([arg isEqualToString:@"--seconds"] && i+1<argc) seconds = atof(argv[++i]);
            else { fprintf(stderr,"Usage: bluetooth-anchor --list | --peer 'Paired name' [--seconds 60]\n"); return 2; }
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
        AnchorPeer *client = [AnchorPeer new];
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
