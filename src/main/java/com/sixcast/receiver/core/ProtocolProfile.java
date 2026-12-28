/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** The wire protocol is independent of the phone app and Android versions. */
public enum ProtocolProfile {
    LEGACY("1.0", "1.0 兼容", 1, 0), MODERN("3.2", "3.2 新协议（测试）", 3, 2);
    public final String id,label;
    public final int major,minor;
    ProtocolProfile(String id,String label,int major,int minor){this.id=id;this.label=label;this.major=major;this.minor=minor;}
    public boolean modern(){return this==MODERN;}
    public byte[] hello(){return new Proto.Builder().number(1,major).number(2,minor).build();}
    public static ProtocolProfile saved(String id){for(ProtocolProfile value:values())if(value.id.equals(id))return value;return MODERN;}
}
