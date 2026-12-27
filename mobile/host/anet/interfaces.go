// The mobile host publishes only its explicit tsnet packet socket, never
// local interface candidates. Use public APIs instead of Go runtime internals.
package anet

import (
    "net"
    "runtime"
)
func Interfaces() ([]net.Interface, error) {
    if runtime.GOOS=="android" || runtime.GOOS=="ios" {return nil,nil}
    return net.Interfaces()
}
func InterfaceAddrsByInterface(iface *net.Interface)([]net.Addr,error) { return iface.Addrs() }
func InterfaceAddrs()([]net.Addr,error) { return net.InterfaceAddrs() }
